package com.smartcampus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartcampus.ai.LlmClient;
import com.smartcampus.dto.ChatMessage;
import com.smartcampus.entity.Clazz;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.Teacher;
import com.smartcampus.entity.User;
import com.smartcampus.entity.Warning;
import com.smartcampus.mapper.ClazzMapper;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.mapper.UserMapper;
import com.smartcampus.mapper.WarningMapper;
import com.smartcampus.util.GradePoints;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 学业预警服务（任务9）。
 *
 * <p>流程：扫描全部学生 → 按 GradePoints 同一口径算加权绩点/挂科门数 → 命中阈值生成预警
 * → 幂等写入 warning 表 → 给该生辅导员推送站内通知。</p>
 *
 * <p>三条关键约束（都是踩过的坑，改动前先看这里）：</p>
 * <ol>
 *   <li><b>GPA 口径</b>：与 {@code SelectionServiceImpl#getGpa} 完全一致——有效选课
 *       (status=1 或历史 NULL)、已录成绩、课程学分非空，按 credit 加权求平均。
 *       无任何有效成绩的学生不参与判定（否则 0 分会被误判为 GPA=0 的全员预警）。</li>
 *   <li><b>辅导员链路</b>：clazz.counselor_id 存的是 <b>teacher.id</b>，不是 sys_user.id。
 *       正确链路 student.class_id → clazz.counselor_id → teacher.id → teacher.teacher_no
 *       → sys_user.username = teacher_no → sys_user.id。任一环断了退化为管理员账号。</li>
 *   <li><b>LLM 降级</b>：provider 指定的服务商未配置 Key（或调用超时/报错）时立刻转本地模板，
 *       绝不因无 Key 抛异常；本轮失败一次后后续预警直接走模板，不再逐条等超时。</li>
 * </ol>
 */
@Slf4j
@Service
public class WarningService {

    /** 预警阈值：加权绩点低于该值 */
    private static final double GPA_THRESHOLD = 2.0;

    /** 预警阈值：挂科门数达到该值 */
    private static final int FAIL_THRESHOLD = 2;

    /** LLM 单次调用超时（秒）；接口本身没有超时参数，只能用 Future 卡时间 */
    private static final int LLM_TIMEOUT_SECONDS = 10;

    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** LLM 调用放独立守护线程池，超时后立刻放弃，不拖住定时任务/接口线程 */
    private static final ExecutorService LLM_EXECUTOR = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "warning-llm");
        t.setDaemon(true);
        return t;
    });

    private final StudentMapper studentMapper;
    private final ClazzMapper clazzMapper;
    private final TeacherMapper teacherMapper;
    private final UserMapper userMapper;
    private final SelectionMapper selectionMapper;
    private final CourseMapper courseMapper;
    private final WarningMapper warningMapper;
    private final NotificationService notificationService;

    /** 全部 LlmClient 实现（deepseek / ollama），按 name() 与 ai.provider 匹配 */
    private final List<LlmClient> llmClients;

    /** 与 application.yml 的 ai.provider 一致（默认 deepseek） */
    @Value("${ai.provider:deepseek}")
    private String provider;

    @Value("${app.current-semester:2026-2027-1}")
    private String currentSemester;

    // ---- 单轮检测内的 LLM 状态（checkAndGenerate 是 synchronized，字段安全） ----
    private boolean llmDead;
    private boolean llmResolved;
    private LlmClient llmClient;
    private boolean llmUsedInThisRun;

    public WarningService(StudentMapper studentMapper, ClazzMapper clazzMapper,
                          TeacherMapper teacherMapper, UserMapper userMapper,
                          SelectionMapper selectionMapper, CourseMapper courseMapper,
                          WarningMapper warningMapper, NotificationService notificationService,
                          List<LlmClient> llmClients) {
        this.studentMapper = studentMapper;
        this.clazzMapper = clazzMapper;
        this.teacherMapper = teacherMapper;
        this.userMapper = userMapper;
        this.selectionMapper = selectionMapper;
        this.courseMapper = courseMapper;
        this.warningMapper = warningMapper;
        this.notificationService = notificationService;
        this.llmClients = llmClients;
    }

    // ==================================================================================
    // 对外接口
    // ==================================================================================

    /**
     * 预警列表。按 GPA 升序（最危险在前）、挂科数降序排列。
     */
    public List<Map<String, Object>> list(String semester) {
        String sem = normalizeSemester(semester);
        List<Warning> warnings = warningMapper.selectList(new LambdaQueryWrapper<Warning>()
                .eq(Warning::getSemester, sem));
        if (warnings.isEmpty()) {
            return new ArrayList<>();
        }

        Map<Long, Student> studentMap = new HashMap<>();
        for (Warning w : warnings) {
            if (w.getStudentId() != null) {
                studentMap.put(w.getStudentId(), null);
            }
        }
        if (!studentMap.isEmpty()) {
            List<Student> students = studentMapper.selectList(new LambdaQueryWrapper<Student>()
                    .in(Student::getId, studentMap.keySet()));
            for (Student s : students) {
                studentMap.put(s.getId(), s);
            }
        }

        Map<Long, Clazz> clazzMap = new HashMap<>();
        for (Clazz c : clazzMapper.selectList(null)) {
            clazzMap.put(c.getId(), c);
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Warning w : warnings) {
            Student s = studentMap.get(w.getStudentId());
            if (s == null) {
                // 学生档案已删除（如测试数据回滚），预警记录失去展示主体，跳过
                continue;
            }
            Clazz clazz = s.getClassId() == null ? null : clazzMap.get(s.getClassId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", w.getId());
            m.put("studentId", w.getStudentId());
            m.put("studentNo", s.getStudentNo() == null ? "" : s.getStudentNo());
            m.put("studentName", s.getName() == null ? "" : s.getName());
            m.put("className", clazz == null || clazz.getName() == null ? "" : clazz.getName());
            m.put("gpa", w.getGpa() == null ? null
                    : w.getGpa().setScale(2, RoundingMode.HALF_UP).doubleValue());
            m.put("failCount", w.getFailCount() == null ? 0 : w.getFailCount());
            m.put("content", w.getContent() == null ? "" : w.getContent());
            m.put("notified", w.getNotified() == null ? 0 : w.getNotified());
            m.put("createTime", w.getCreateTime() == null ? null
                    : w.getCreateTime().format(TIME_FORMAT));
            rows.add(m);
        }

        // 最危险的在最前：GPA 升序（null 视为无害，排最后），同 GPA 时挂科多的在前
        rows.sort((a, b) -> {
            Double ga = (Double) a.get("gpa");
            Double gb = (Double) b.get("gpa");
            int cmp;
            if (ga == null && gb == null) {
                cmp = 0;
            } else if (ga == null) {
                cmp = 1;
            } else if (gb == null) {
                cmp = -1;
            } else {
                cmp = Double.compare(ga, gb);
            }
            if (cmp != 0) {
                return cmp;
            }
            return Integer.compare((Integer) b.get("failCount"), (Integer) a.get("failCount"));
        });
        return rows;
    }

    /**
     * 执行一次全量检测并返回汇总。
     *
     * <p>幂等规则：同一 (student_id, semester) 只保留一条记录。
     * 已存在则更新 gpa/fail_count/content/create_time，不重复 insert；
     * 站内通知只在「首次生成」或「历史记录尚未成功推送(notified=0)」时发送，
     * 已推送过(notified=1)的学生即使文案/数据刷新也不再发第二条，避免每天 8 点刷屏。
     * 情况好转（不再命中阈值）的旧记录保留为历史，不自动撤销/删除。</p>
     *
     * @param semester 学期标识，为空时取 app.current-semester
     * @return scanned/triggered/created/updated/notified/llmUsed
     */
    public synchronized Map<String, Object> checkAndGenerate(String semester) {
        long start = System.currentTimeMillis();
        String sem = normalizeSemester(semester);

        // 每轮重新探测 LLM：上一轮失败可能是临时故障（如 Ollama 后来起来了）
        llmDead = false;
        llmResolved = false;
        llmClient = null;
        llmUsedInThisRun = false;

        List<Student> students = studentMapper.selectList(null);
        Map<Long, Course> courseMap = new HashMap<>();
        for (Course c : courseMapper.selectList(null)) {
            courseMap.put(c.getId(), c);
        }
        Map<Long, Course> courses = courseMap;

        // 一次性取出所有有效成绩记录，在内存里按学生归并，避免 N+1 查询
        List<Selection> selections = selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                .and(q -> q.eq(Selection::getStatus, Selection.STATUS_ACTIVE)
                        .or().isNull(Selection::getStatus))
                .isNotNull(Selection::getScore));

        Map<Long, StudentStat> statMap = new HashMap<>();
        for (Student s : students) {
            statMap.put(s.getId(), new StudentStat(s));
        }
        for (Selection se : selections) {
            StudentStat st = statMap.get(se.getStudentId());
            if (st == null || se.getScore() == null) {
                continue;
            }
            Course c = courses.get(se.getCourseId());
            if (c == null || c.getCredit() == null || c.getCredit() <= 0) {
                continue;
            }
            double score = se.getScore().doubleValue();
            double credit = c.getCredit();
            st.creditSum += credit;
            st.pointSum += GradePoints.fromScore(score) * credit;
            if (score < 60) {
                st.failCount++;
                st.failCourses.add(c.getName() == null ? "未命名课程" : c.getName());
                st.failDetails.add((c.getName() == null ? "未命名课程" : c.getName())
                        + "（" + plainScore(score) + " 分）");
            }
        }

        // ---- 辅导员/管理员映射预载 ----
        Map<Long, Clazz> clazzMap = new HashMap<>();
        for (Clazz c : clazzMapper.selectList(null)) {
            clazzMap.put(c.getId(), c);
        }
        Map<Long, Teacher> teacherMap = new HashMap<>();
        for (Teacher t : teacherMapper.selectList(null)) {
            teacherMap.put(t.getId(), t);
        }
        List<User> users = userMapper.selectList(null);
        Map<String, User> userByName = new HashMap<>();
        Long adminUserId = null;
        for (User u : users) {
            if (u.getUsername() != null) {
                userByName.put(u.getUsername().trim(), u);
            }
            if (adminUserId == null && "ADMIN".equalsIgnoreCase(u.getRole())
                    && (u.getStatus() == null || u.getStatus() == 1)) {
                adminUserId = u.getId();
            }
        }

        // ---- 现有预警记录：以 studentId 为键做幂等 ----
        Map<Long, Warning> existMap = new HashMap<>();
        for (Warning w : warningMapper.selectList(new LambdaQueryWrapper<Warning>()
                .eq(Warning::getSemester, sem))) {
            existMap.put(w.getStudentId(), w);
        }

        int scanned = students.size();
        int evaluated = 0;
        int triggered = 0;
        int created = 0;
        int updated = 0;
        int notified = 0;
        int counselorFallback = 0;

        for (Student s : students) {
            StudentStat st = statMap.get(s.getId());
            if (st == null || st.creditSum <= 0) {
                // 没有任何有效成绩 → 无法评估，跳过（不能按 GPA=0 全员误报）
                continue;
            }
            evaluated++;
            double gpa = round2(st.pointSum / st.creditSum);
            boolean lowGpa = gpa < GPA_THRESHOLD;
            boolean manyFails = st.failCount >= FAIL_THRESHOLD;
            if (!lowGpa && !manyFails) {
                continue;
            }
            triggered++;

            String content = generateContent(s, st, gpa);
            Warning w = existMap.get(s.getId());
            boolean isNew = (w == null);
            BigDecimal oldGpa = null;
            Integer oldFail = null;
            if (isNew) {
                w = new Warning();
                w.setStudentId(s.getId());
                w.setSemester(sem);
                w.setNotified(0);
            } else {
                // 覆盖前留一份旧值，用于判定"预警状态是否实质变化"
                oldGpa = w.getGpa();
                oldFail = w.getFailCount();
            }
            w.setGpa(BigDecimal.valueOf(gpa).setScale(2, RoundingMode.HALF_UP));
            w.setFailCount(st.failCount);
            w.setContent(content);
            w.setCreateTime(LocalDateTime.now());
            if (isNew) {
                warningMapper.insert(w);
                created++;
            } else {
                warningMapper.updateById(w);
                updated++;
            }

            // 通知去重规则（避免每天 8 点刷屏）：
            //   1) 首次生成 → 发；
            //   2) 历史记录还没成功推送过（notified=0，比如上次定位不到接收人）→ 发；
            //   3) 预警状态实质变化（GPA 或挂科门数变了，说明学业在恶化或好转）→ 重新发一次；
            //   其余情况只更新 warning 记录本身，不再产生新通知。
            boolean stateChanged = !isNew
                    && (oldGpa == null || w.getGpa() == null || oldGpa.compareTo(w.getGpa()) != 0
                    || oldFail == null || !oldFail.equals(st.failCount));
            if (isNew || w.getNotified() == null || w.getNotified() == 0 || stateChanged) {
                Long counselorUserId = resolveCounselorUserId(s, clazzMap, teacherMap,
                        userByName, adminUserId);
                if (counselorUserId == null) {
                    log.warn("学生 {} 的预警 {} 无法定位接收人（无辅导员且无管理员账号），跳过通知",
                            s.getStudentNo(), w.getId());
                } else {
                    if (adminUserId != null && counselorUserId.equals(adminUserId)) {
                        counselorFallback++;
                    }
                    notificationService.create(counselorUserId, "WARNING", "学业预警提醒",
                            content, "warning", w.getId());
                    w.setNotified(1);
                    warningMapper.updateById(w);
                    notified++;
                }
            }
        }

        long cost = System.currentTimeMillis() - start;
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("scanned", scanned);
        summary.put("triggered", triggered);
        summary.put("created", created);
        summary.put("updated", updated);
        summary.put("notified", notified);
        summary.put("llmUsed", llmUsedInThisRun);
        log.info("学业预警检测完成: 学期={}, 扫描学生={}, 参与评估={}, 命中={}, 新增={}, 更新={}, "
                        + "推送通知={}, LLM={}, 辅导员回退管理员={}, 耗时={}ms",
                sem, scanned, evaluated, triggered, created, updated, notified,
                llmUsedInThisRun ? "已使用" : "未使用(本地模板)", counselorFallback, cost);
        return summary;
    }

    // ==================================================================================
    // 文案生成：LLM 优先 + 本地模板兜底
    // ==================================================================================

    private String generateContent(Student s, StudentStat st, double gpa) {
        String llmText = callLlmWithTimeout(buildPromptMessages(s, st, gpa));
        if (llmText != null) {
            llmUsedInThisRun = true;
            return llmText;
        }
        return fallbackContent(s.getName(), gpa, st.failCount, joinCourses(st.failCourses));
    }

    private List<ChatMessage> buildPromptMessages(Student s, StudentStat st, double gpa) {
        String system = "你是一名高校学业辅导老师，负责给学业出现困难的学生写一段温和的关怀提醒。"
                + "要求：用中文，120~200字；称呼学生姓名；点出具体问题（绩点偏低或挂科门数多，"
                + "引用给出的真实数据）；给出两条具体、可执行的建议；语气关怀、不吓人、不批评；"
                + "不使用 markdown、列表符号和标题，只输出正文，不要复述这些要求。";
        StringBuilder user = new StringBuilder();
        user.append("学生姓名：").append(s.getName() == null ? "同学" : s.getName()).append("；");
        user.append("本学期加权绩点：").append(formatGpa(gpa)).append("（满分4.0）；");
        user.append("不及格课程：");
        if (st.failDetails.isEmpty()) {
            user.append("无");
        } else {
            user.append(String.join("、", st.failDetails));
        }
        user.append("，共").append(st.failCount).append("门。");
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(new ChatMessage("system", system));
        messages.add(new ChatMessage("user", user.toString()));
        return messages;
    }

    /**
     * 带超时的 LLM 调用。任何异常都只返回 null（由调用方回落模板），不向上抛。
     * 本轮判定不可用后直接短路，避免每个学生都等一次超时。
     */
    private String callLlmWithTimeout(List<ChatMessage> messages) {
        if (llmDead) {
            return null;
        }
        if (!llmResolved) {
            llmResolved = true;
            llmClient = resolveClient();
            if (llmClient == null) {
                llmDead = true;
                log.info("未找到已配置且可用的 LLM 服务商(ai.provider={})，本轮预警全部使用本地模板", provider);
            }
        }
        if (llmClient == null) {
            return null;
        }
        final LlmClient client = llmClient;
        Future<String> future = LLM_EXECUTOR.submit(() -> client.chat(messages));
        try {
            String raw = future.get(LLM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            String cleaned = cleanLlmText(raw);
            if (cleaned == null) {
                log.warn("LLM 返回内容不合格(空/过短/过长)，本轮后续预警改用本地模板");
                llmDead = true;
            }
            return cleaned;
        } catch (TimeoutException e) {
            future.cancel(true);
            llmDead = true;
            log.warn("LLM 调用超时({}s)，本轮后续预警全部使用本地模板", LLM_TIMEOUT_SECONDS);
            return null;
        } catch (Exception e) {
            future.cancel(true);
            llmDead = true;
            log.warn("LLM 调用失败，本轮后续预警全部使用本地模板：{}", e.getMessage());
            return null;
        }
    }

    /** 选 provider 指定的服务商；未配置 Key 时不再尝试云端，只接受其他"已配置"的本地服务商 */
    private LlmClient resolveClient() {
        return llmClients.stream().filter(c -> "ollama".equalsIgnoreCase(c.name()) && c.isConfigured())
                .findFirst().orElse(null);
    }

    /** 清洗 LLM 输出：去 markdown/换行，长度不合理直接判废 */
    private static String cleanLlmText(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.replace("**", "")
                .replace("##", "")
                .replace("`", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (t.startsWith("\"") || t.startsWith("“")) {
            t = t.substring(1);
        }
        if (t.endsWith("\"") || t.endsWith("”")) {
            t = t.substring(0, t.length() - 1);
        }
        t = t.trim();
        // 太短说明模型拒答/答非所问；太长超出通知阅读长度，统一交给模板更可控
        if (t.length() < 60 || t.length() > 320) {
            return null;
        }
        return t;
    }

    /**
     * 本地兜底模板（LLM 不可用时用户真正看到的内容）。
     * 三种情况分别成文：仅绩点偏低 / 仅挂科多 / 两者兼有。
     */
    public static String fallbackContent(String name, double gpa, int failCount, String courseNames) {
        String who = (name == null || name.isBlank()) ? "同学" : name;
        String courses = (courseNames == null || courseNames.isBlank()) ? "相关课程" : courseNames;
        String gpaText = formatGpa(gpa);
        if (gpa < GPA_THRESHOLD && failCount >= FAIL_THRESHOLD) {
            return who + "同学，你好。老师查看了你本学期的学习情况：加权绩点 " + gpaText
                    + "，同时有 " + failCount + " 门课程没有及格（" + courses
                    + "），需要重点关注。这多是方法和节奏的问题，不是能力问题，现在调整来得及。"
                    + "建议分三步走：一是和辅导员约一次面谈，把课程按难度排优先级；"
                    + "二是向任课老师确认补考安排，先补最有把握的一到两门；"
                    + "三是每门课建一份疑问清单，每周找老师或同学清一次。别一个人扛，有困难随时找老师。";
        }
        if (failCount >= FAIL_THRESHOLD) {
            return who + "同学，你好。老师看了你本学期的成绩：有 " + failCount + " 门课程没有及格（"
                    + courses + "）。不及格会直接影响学分和毕业审核，要尽早重视；"
                    + "学校每学期都有补考和重修，现在准备来得及。建议尽快做三件事："
                    + "一是找任课老师确认补考范围和考试时间，按章节整理提纲；"
                    + "二是把这 " + failCount + " 门课按难度排序，先集中攻克最有把握的一到两门；"
                    + "三是和成绩较好的同学组队复习，遇到卡点及时问清楚。老师相信你能补回来。";
        }
        return who + "同学，你好。老师查看了你本学期的学习情况：加权绩点 " + gpaText
                + "，暂时低于 2.0 的预警线。绩点偏低往往说明部分课程的基础还不够扎实，及时调整完全来得及。"
                + "建议这两周做两件事：一是找出绩点最低的两门课，对照教学大纲逐章补齐薄弱环节；"
                + "二是每周固定两个晚上自习，课后主动向任课老师请教不懂的地方。遇到困难随时来找老师。";
    }

    // ==================================================================================
    // 内部工具
    // ==================================================================================

    private String normalizeSemester(String semester) {
        return (semester == null || semester.isBlank()) ? currentSemester : semester.trim();
    }

    /**
     * 辅导员映射（clazz.counselor_id 是 teacher.id，不是 sys_user.id）：
     * student.class_id → clazz.counselor_id → teacher.id → teacher.teacher_no
     * → sys_user.username = teacher_no → sys_user.id。
     * 任一环缺失时退化为管理员账号，保证预警至少能被管理员看到。
     */
    private Long resolveCounselorUserId(Student s, Map<Long, Clazz> clazzMap,
                                        Map<Long, Teacher> teacherMap,
                                        Map<String, User> userByName, Long adminUserId) {
        if (s.getClassId() != null) {
            Clazz c = clazzMap.get(s.getClassId());
            if (c != null && c.getCounselorId() != null) {
                Teacher t = teacherMap.get(c.getCounselorId());
                if (t != null && t.getTeacherNo() != null) {
                    User u = userByName.get(t.getTeacherNo().trim());
                    if (u != null && (u.getStatus() == null || u.getStatus() == 1)) {
                        return u.getId();
                    }
                }
            }
        }
        return adminUserId;
    }

    private static String joinCourses(List<String> names) {
        if (names == null || names.isEmpty()) {
            return "相关课程";
        }
        if (names.size() <= 3) {
            return String.join("、", names);
        }
        return String.join("、", names.subList(0, 3)) + "等";
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static String formatGpa(double gpa) {
        return BigDecimal.valueOf(gpa).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String plainScore(double score) {
        return BigDecimal.valueOf(score).stripTrailingZeros().toPlainString();
    }

    /** 单个学生的成绩汇总，仅本轮检测内使用 */
    private static final class StudentStat {
        private final Student student;
        private double creditSum;
        private double pointSum;
        private int failCount;
        private final List<String> failCourses = new ArrayList<>();
        private final List<String> failDetails = new ArrayList<>();

        private StudentStat(Student student) {
            this.student = student;
        }
    }
}
