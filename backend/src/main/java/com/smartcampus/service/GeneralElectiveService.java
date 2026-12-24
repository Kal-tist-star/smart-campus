package com.smartcampus.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.config.CurrentSemester;
import com.smartcampus.util.ScheduleUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.MessageDigest;
import java.time.*;
import java.util.*;

import static com.smartcampus.service.AcademicRules.*;

/** F07 通识选修课智能补缺与停课补选。阶段检查与在校总要求分别核算；补选在窗口内由服务端校验后写入。 */
@Service
@RequiredArgsConstructor
public class GeneralElectiveService {
    private final JdbcTemplate db;
    private final AcademicRegistry registry;
    private final CourseRecommendationService recommendation;
    private final SelectionService selectionService;
    private final NotificationService notifications;
    private final CurrentSemester term;
    private final PlatformTransactionManager tx;
    private final ObjectMapper json;

    public record SelectRequest(Long windowId, Long targetCourseId, Long cancelledCourseId, String idempotencyKey) {}

    private record Rule(String version, double total, String excerpt, String source, String paragraph) {}
    private record Checkpoint(long id, String version, double required, String cutoff, String excerpt, String source, String paragraph) {}
    private record Window(long id, String name, String kind, LocalDateTime opens, LocalDateTime closes, String excerpt, String source, String paragraph) {}

    private Rule rule(String level) {
        List<Rule> rows = db.query("""
                select * from general_rule where semester=? and education_level=? and published=1 and ? between valid_from and valid_to
                """, (rs, i) -> new Rule(rs.getString("version"), rs.getDouble("total_credits"), rs.getString("excerpt"),
                rs.getString("source_url"), rs.getString("paragraph")), term.value(), level, LocalDate.now(AcademicRegistry.SCHOOL));
        return rows.size() == 1 ? rows.get(0) : null;
    }

    private Checkpoint checkpoint(String level, String enrollYear) {
        if (level == null || enrollYear == null) return null;
        List<Checkpoint> rows = db.query("""
                select * from general_checkpoint where semester=? and education_level=? and enroll_year=? and published=1
                """, (rs, i) -> new Checkpoint(rs.getLong("id"), rs.getString("version"), rs.getDouble("required_credits"),
                rs.getString("cutoff_semester"), rs.getString("excerpt"), rs.getString("source_url"), rs.getString("paragraph")),
                term.value(), level, enrollYear);
        return rows.size() == 1 ? rows.get(0) : null;
    }

    private List<Window> openWindows() {
        return db.query("""
                select * from selection_window where semester=? and kind in ('CANCEL_MAKEUP','LATE_FIRST_ROUND') and published=1 and ? between opens_at and closes_at order by id
                """, (rs, i) -> new Window(rs.getLong("id"), rs.getString("name"), rs.getString("kind"),
                rs.getObject("opens_at", LocalDateTime.class), rs.getObject("closes_at", LocalDateTime.class),
                rs.getString("excerpt"), rs.getString("source_url"), rs.getString("paragraph")),
                term.value(), LocalDateTime.now(AcademicRegistry.SCHOOL));
    }

    private boolean eligible(AcademicRegistry.Student student, Window w, Long original) {
        if (student.level() == null || student.enrollYear() == null || rule(student.level()) == null) return false;
        if ("LATE_FIRST_ROUND".equals(w.kind()) && original == null)
            return db.queryForObject("select count(*) from missed_round_roster where window_id=? and student_id=? and confirmed_at<=now()",
                    Integer.class, w.id(), student.id()) == 1;
        if (!"CANCEL_MAKEUP".equals(w.kind()) || original == null) return false;
        return db.queryForObject("""
                select count(*) from selection s join course_cancel x on x.course_id=s.course_id
                join course c on c.id=s.course_id
                where s.student_id=? and s.course_id=? and s.status=3 and x.semester=? and c.semester=x.semester
                and c.course_category='GENERAL_ELECTIVE' and not exists (
                    select 1 from makeup_request m where m.student_id=s.student_id
                    and m.cancelled_course_id=s.course_id and m.status='DONE')
                """, Integer.class, student.id(), original, term.value()) == 1;
    }

    public Map<String, Object> status(String username) {
        var student = registry.student(username);
        List<Attempt> attempts = registry.attempts(student.id());
        List<AcademicRegistry.Enrollment> enrollments = registry.enrollments(student.id());
        Set<Long> cancelledIds = new HashSet<>(db.queryForList("select course_id from course_cancel", Long.class));
        Rule rule = rule(student.level());
        Checkpoint cp = checkpoint(student.level(), student.enrollYear());
        Set<String> earnedCodes = passedCodesBy(attempts, GENERAL_ELECTIVE, null);
        Set<String> stageCodes = passedCodesBy(attempts, GENERAL_ELECTIVE, cp == null ? null : cp.cutoff());
        Map<String, Double> credits = registry.creditByCode(earnedCodes);
        double earned = creditsOf(earnedCodes, credits), stageEarned = creditsOf(stageCodes, credits);
        List<Map<String, Object>> inProgress = new ArrayList<>(), cancelled = new ArrayList<>();
        double inProgressCredits = 0, cancelledCredits = 0;
        for (var e : enrollments) {
            if (!GENERAL_ELECTIVE.equals(e.category()) || e.score() != null) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("courseId", e.courseId());
            row.put("code", e.code());
            row.put("name", e.name());
            row.put("credits", e.credit());
            row.put("semester", e.semester());
            row.put("online", e.scheduleTime() == null || e.scheduleTime().isBlank() || !ScheduleUtils.hasKnownSchedule(e.scheduleTime()));
            if (Integer.valueOf(1).equals(e.status()) && term.isCurrent(e.semester())) {
                inProgress.add(row);
                inProgressCredits += e.credit() == null ? 0 : e.credit();
            } else if (Integer.valueOf(3).equals(e.status()) || cancelledIds.contains(e.courseId())) {
                row.put("cancelledAt", db.queryForObject("select cancelled_at from course_cancel where course_id=?", LocalDateTime.class, e.courseId()));
                cancelled.add(row);
                cancelledCredits += e.credit() == null ? 0 : e.credit();
            }
        }
        List<Window> windows = openWindows();
        List<Map<String, Object>> routes = new ArrayList<>();
        List<String> issues = new ArrayList<>();
        double stageShortfall = cp == null ? 0 : Math.max(0, cp.required() - stageEarned);
        double totalShortfall = rule == null ? 0 : Math.max(0, rule.total() - earned);
        for (Window w : windows) {
            if ("CANCEL_MAKEUP".equals(w.kind())) {
                for (var row : cancelled) {
                    Long original = ((Number) row.get("courseId")).longValue();
                    if (!eligible(student, w, original)) continue;
                    var option = route(w, null);
                    option.put("cancelledCourseId", original);
                    option.put("originalName", row.get("name"));
                    routes.add(option);
                }
            } else if (eligible(student, w, null)) routes.add(route(w, null));
        }
        boolean online = !routes.isEmpty();
        if (!online && !windows.isEmpty()) issues.add("未核实可用的停开或错过首轮资格，请联系教务处核对。");
        if (student.level() == null || student.enrollYear() == null)
            issues.add("学籍层次或入学年级未登记，请联系教务处核实。");
        else if (cp == null) issues.add("未登记适用于 " + student.enrollYear() + " 级" + student.level() + " 的阶段检查要求，阶段进度待核实");
        if (student.level() != null && rule == null) issues.add("未登记适用于" + student.level() + "的通识选修在校总要求，总进度待核实");
        // 仅因阶段欠分（总要求已达）的学生按通知到教务处办理；线上窗口仍并列展示供停开或错过首轮情形使用。
        if (cp != null && stageShortfall > 0 && (!online || totalShortfall == 0))
            routes.add(Map.of("kind", "OFFICE", "online", false, "label", "阶段欠分需到教务处办理",
                    "note", "阶段检查欠 " + trim(stageShortfall) + " 学分，仅因阶段欠分须按通知到教务处办理"));
        List<Map<String, Object>> recommendations = new ArrayList<>();
        var candidates = recommendation.recommend(username, null, null, null, null, 50);
        var courses = registry.courses(candidates.stream().map(c -> ((Number) c.get("courseId")).longValue()).toList());
        for (Map<String, Object> c : candidates) {
            long id = ((Number) c.get("courseId")).longValue();
            var info = courses.get(id);
            if (info == null || !GENERAL_ELECTIVE.equals(info.category()) || cancelledIds.contains(id) || earnedCodes.contains(info.code())) continue;
            Map<String, Object> row = new LinkedHashMap<>(c);
            row.put("code", info.code());
            row.put("online", info.scheduleTime() == null || info.scheduleTime().isBlank());
            row.put("eligible", online);
            row.put("reason", (!online ? "暂未核实线上补选资格；" : "符合当期开课、资格、时间与容量要求；") + c.get("reason"));
            recommendations.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("student", student);
        out.put("computedAt", LocalDateTime.now(AcademicRegistry.SCHOOL));
        out.put("rule", rule == null ? null : Map.of("version", rule.version(), "total", rule.total(), "excerpt", rule.excerpt(),
                "source", rule.source(), "paragraph", rule.paragraph()));
        out.put("checkpoint", cp == null ? null : Map.of("id", cp.id(), "version", cp.version(), "required", cp.required(),
                "cutoffSemester", cp.cutoff(), "excerpt", cp.excerpt(), "source", cp.source(), "paragraph", cp.paragraph()));
        Map<String, Object> numbers = new LinkedHashMap<>();
        numbers.put("earned", earned);
        numbers.put("stageEarned", stageEarned);
        numbers.put("stageRequired", cp == null ? null : cp.required());
        numbers.put("stageShortfall", cp == null ? null : stageShortfall);
        numbers.put("totalRequired", rule == null ? null : rule.total());
        numbers.put("totalShortfall", rule == null ? null : totalShortfall);
        numbers.put("inProgress", inProgressCredits);
        numbers.put("projected", earned + inProgressCredits);
        numbers.put("cancelledCredits", cancelledCredits);
        out.put("numbers", numbers);
        out.put("inProgress", inProgress);
        out.put("cancelled", cancelled);
        out.put("routes", routes);
        out.put("recommendations", recommendations);
        out.put("issues", issues);
        out.put("receipts", receipts(username));
        out.put("notice", "阶段检查按通知指定的截止学期取数，之后获得的学分只更新当前进度。停开课程保留原记录，可按开放窗口补选。");
        return out;
    }

    private Map<String, Object> route(Window w, String note) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("kind", w.kind());
        r.put("online", true);
        r.put("windowId", w.id());
        r.put("windowName", w.name());
        r.put("closesAt", w.closes());
        r.put("label", "CANCEL_MAKEUP".equals(w.kind()) ? "停开补选（线上）" : "错过首轮补选（线上）");
        r.put("excerpt", w.excerpt());
        r.put("source", w.source());
        r.put("paragraph", w.paragraph());
        if (note != null) r.put("note", note);
        return r;
    }

    /** 办理入口：无事务外壳，失败时单独留痕后把原因返回给学生。 */
    public Map<String, Object> submit(String username, SelectRequest req) {
        var student = registry.student(username);
        if (req.idempotencyKey() == null || !req.idempotencyKey().matches("[a-zA-Z0-9_-]{8,80}"))
            throw new IllegalArgumentException("请提供 8 至 80 位的幂等键");
        String hash = hash(req.windowId(), req.targetCourseId(), req.cancelledCourseId());
        TransactionTemplate template = new TransactionTemplate(tx);
        try {
            return template.execute(status -> doSelect(student, req, hash));
        } catch (RuntimeException e) {
            recordFailure(student.id(), req, hash, e.getMessage());
            throw e;
        }
    }

    private Map<String, Object> doSelect(AcademicRegistry.Student student, SelectRequest req, String hash) {
        db.queryForList("select id from student where id=? for update", student.id());
        List<Map<String, Object>> prior = db.queryForList("select * from makeup_request where student_id=? and idempotency_key=? and status='DONE'", student.id(), req.idempotencyKey());
        if (!prior.isEmpty()) {
            if (!hash.equals(prior.get(0).get("body_hash"))) throw new IllegalArgumentException("幂等键已用于其他补选内容");
            return read(prior.get(0));
        }
        Window w = db.query("select * from selection_window where id=? and semester=? and published=1 for share", (rs, i) -> new Window(rs.getLong("id"),
                rs.getString("name"), rs.getString("kind"), rs.getObject("opens_at", LocalDateTime.class),
                rs.getObject("closes_at", LocalDateTime.class), rs.getString("excerpt"), rs.getString("source_url"), rs.getString("paragraph")),
                req.windowId(), term.value()).stream().findFirst().orElseThrow(() -> new ForbiddenException("补选窗口不存在或未发布"));
        LocalDateTime now = LocalDateTime.now(AcademicRegistry.SCHOOL);
        if (now.isBefore(w.opens()) || now.isAfter(w.closes()))
            throw new IllegalArgumentException("补选窗口「" + w.name() + "」已关闭（" + w.opens() + " 至 " + w.closes() + "），请等待下一轮或联系教务处");
        var course = registry.courses(List.of(req.targetCourseId())).get(req.targetCourseId());
        if (course == null) throw new IllegalArgumentException("目标课程不存在");
        if (!term.isCurrent(course.semester())) throw new IllegalArgumentException("只能补选当前学期的课程");
        if (!GENERAL_ELECTIVE.equals(course.category())) throw new IllegalArgumentException("本窗口仅办理通识选修课补选");
        if (db.queryForObject("select count(*) from course_cancel where course_id=?", Integer.class, course.id()) > 0)
            throw new IllegalArgumentException("该课程已停开，请选择其他课程");
        if ("CANCEL_MAKEUP".equals(w.kind())) {
            if (req.cancelledCourseId() == null) throw new IllegalArgumentException("停开补选须指定停开的原课程");
        }
        if (!eligible(student, w, req.cancelledCourseId()))
            throw new ForbiddenException("未核实当期补选资格或停开课已补选，请联系教务处");
        if (coursePassed(registry.attempts(student.id()), course.code()))
            throw new IllegalArgumentException("该课程已通过，不可重复补选");
        Map<String, Object> before = numbers(student);
        try {
            // 复用选课主逻辑：学生行锁、重复选课、容量 CAS、时间冲突、学分上限。
            selectionService.selectCourse(student.id(), req.targetCourseId());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(e.getMessage());
        }
        Map<String, Object> after = numbers(student);
        String receipt = receiptNo();
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("receiptNo", receipt);
        detail.put("kind", w.kind());
        detail.put("window", w.name());
        detail.put("ruleVersion", after.get("ruleVersion"));
        detail.put("checkpointVersion", after.get("checkpointVersion"));
        detail.put("target", Map.of("courseId", course.id(), "name", course.name(), "credits", course.credit(), "scheduleTime", course.scheduleTime() == null ? "网络课程（无固定节次）" : course.scheduleTime()));
        if (req.cancelledCourseId() != null) detail.put("cancelledCourseId", req.cancelledCourseId());
        Map<String, Object> changes = new LinkedHashMap<>();
        changes.put("earnedBefore", before.get("earned"));
        changes.put("earnedAfter", after.get("earned"));
        changes.put("inProgressAfter", after.get("inProgress"));
        changes.put("projectedAfter", after.get("projected"));
        changes.put("totalRequired", after.get("totalRequired"));
        changes.put("stageShortfall", after.get("stageShortfall"));
        detail.put("generalElective", changes);
        detail.put("completedAt", LocalDateTime.now(AcademicRegistry.SCHOOL).toString());
        db.update("""
                insert into makeup_request(receipt_no,student_id,window_id,kind,cancelled_course_id,target_course_id,idempotency_key,body_hash,status,detail_json)
                values(?,?,?,?,?,?,?,?,'DONE',?)
                """, receipt, student.id(), w.id(), w.kind(), req.cancelledCourseId(), course.id(), req.idempotencyKey(), hash, write(detail));
        var user = db.queryForObject("select id from sys_user where username=? and role='STUDENT'", Long.class, student.no());
        notifications.create(user, "MAKEUP_DONE", "补选已生效", "你已补选「" + course.name() + "」，回执 " + receipt + "。通识选修在修 " + after.get("inProgress") + " 学分。", "ACADEMIC", course.id());
        return detail;
    }

    private Map<String, Object> numbers(AcademicRegistry.Student student) {
        List<Attempt> attempts = registry.attempts(student.id());
        Rule rule = rule(student.level());
        Checkpoint cp = checkpoint(student.level(), student.enrollYear());
        Set<String> earned = passedCodesBy(attempts, GENERAL_ELECTIVE, null);
        Set<String> stage = passedCodesBy(attempts, GENERAL_ELECTIVE, cp == null ? null : cp.cutoff());
        Map<String, Double> credits = registry.creditByCode(earned);
        double inProgress = registry.enrollments(student.id()).stream()
                .filter(e -> GENERAL_ELECTIVE.equals(e.category()) && Integer.valueOf(1).equals(e.status()) && e.score() == null && term.isCurrent(e.semester()))
                .mapToDouble(e -> e.credit() == null ? 0 : e.credit()).sum();
        Map<String, Object> n = new LinkedHashMap<>();
        n.put("earned", creditsOf(earned, credits));
        n.put("stageShortfall", cp == null ? null : Math.max(0, cp.required() - creditsOf(stage, credits)));
        n.put("inProgress", inProgress);
        n.put("projected", creditsOf(earned, credits) + inProgress);
        n.put("totalRequired", rule == null ? null : rule.total());
        n.put("ruleVersion", rule == null ? null : rule.version());
        n.put("checkpointVersion", cp == null ? null : cp.version());
        return n;
    }

    private void recordFailure(long studentId, SelectRequest req, String hash, String error) {
        try {
            new TransactionTemplate(tx).executeWithoutResult(status -> {
                db.update("""
                        insert into makeup_request(receipt_no,student_id,window_id,kind,cancelled_course_id,target_course_id,idempotency_key,body_hash,status,detail_json)
                        values(?,?,?,'FAILED',?,?,?,?,'FAILED',?)
                        on duplicate key update detail_json=values(detail_json)
                        """, receiptNo(), studentId, req.windowId() == null ? 0L : req.windowId(), req.cancelledCourseId(),
                        req.targetCourseId() == null ? 0L : req.targetCourseId(), req.idempotencyKey(), hash,
                        write(Map.of("error", String.valueOf(error), "at", LocalDateTime.now(AcademicRegistry.SCHOOL).toString())));
            });
        } catch (RuntimeException ignored) {
            // 失败留痕不应掩盖原始业务错误
        }
    }

    public List<Map<String, Object>> receipts(String username) {
        var student = registry.student(username);
        List<Map<String, Object>> out = new ArrayList<>();
        for (var row : db.queryForList("select * from makeup_request where student_id=? and status='DONE' order by id desc", student.id())) out.add(read(row));
        return out;
    }

    private Map<String, Object> read(Map<String, Object> row) {
        try {
            Map<String, Object> detail = json.readValue(String.valueOf(row.get("detail_json")), new TypeReference<>() {});
            detail.put("requestId", row.get("id"));
            return detail;
        } catch (Exception e) {
            throw new IllegalStateException("补选回执读取失败", e);
        }
    }

    /** 教务员停开课程：保留原选课记录并标记状态，通知在修学生。 */
    @Transactional
    public Map<String, Object> cancelCourse(long courseId, String reason, String reviewer) {
        if (reason == null || reason.isBlank() || "null".equalsIgnoreCase(reason.strip())) throw new IllegalArgumentException("请填写停开原因");
        var course = registry.courses(List.of(courseId)).get(courseId);
        if (course == null) throw new IllegalArgumentException("课程不存在");
        if (!term.isCurrent(course.semester())) throw new IllegalArgumentException("只能停开当前学期的课程");
        db.queryForList("select id from course where id=? for update", courseId);
        if (db.queryForObject("select count(*) from course_cancel where course_id=?", Integer.class, courseId) > 0)
            throw new IllegalArgumentException("该课程已停开");
        db.update("insert into course_cancel(course_id,semester,cancelled_at,reason,reviewer) values(?,?,?,?,?)",
                courseId, course.semester(), LocalDateTime.now(AcademicRegistry.SCHOOL), reason, reviewer);
        List<Map<String, Object>> affected = db.queryForList("""
                select s.id,s.student_id,u.id user_id from selection s left join student st on st.id=s.student_id
                left join sys_user u on u.username=st.student_no and u.role='STUDENT' and u.status=1
                where s.course_id=? and s.status=1 for update
                """, courseId);
        int pending = 0;
        for (var s : affected) {
            db.update("update selection set status=3 where id=? and status=1", s.get("id"));
            if (s.get("user_id") == null) {
                db.update("insert into pending_cancel_notice(course_id,student_id) values(?,?)", courseId, s.get("student_id"));
                pending++;
                continue;
            }
            notifications.create(((Number) s.get("user_id")).longValue(), "COURSE_CANCELLED", "课程停开通知",
                    "你选修的「" + course.name() + "」已停开，原选课记录已保留。可在补选窗口开放后线上补选其他通识课程。", "ACADEMIC", courseId);
        }
        db.update("update course set selected_count=0 where id=?", courseId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("courseId", courseId);
        out.put("affected", affected.size());
        out.put("pendingNotices", pending);
        out.put("cancelledAt", LocalDateTime.now(AcademicRegistry.SCHOOL));
        return out;
    }

    private String hash(Long window, Long target, Long cancelled) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((window + "|" + target + "|" + cancelled).getBytes()));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String receiptNo() {
        for (int i = 0; i < 5; i++) {
            String no = "MK" + LocalDateTime.now(AcademicRegistry.SCHOOL).format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                    + String.format("%03d", java.util.concurrent.ThreadLocalRandom.current().nextInt(1000));
            if (db.queryForObject("select count(*) from makeup_request where receipt_no=?", Integer.class, no) == 0) return no;
        }
        throw new IllegalStateException("生成回执编号失败");
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("回执序列化失败", e);
        }
    }
}
