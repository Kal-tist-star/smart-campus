package com.smartcampus.service.impl;

import com.smartcampus.util.GradePoints;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Student;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.config.CurrentSemester;
import com.smartcampus.service.CourseService;
import com.smartcampus.service.SelectionService;
import com.smartcampus.service.TeachingTimetable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class SelectionServiceImpl extends ServiceImpl<SelectionMapper, Selection> implements SelectionService {


    private final CourseService courseService;
    private final CourseMapper courseMapper;
    private final StudentMapper studentMapper;
    private final CurrentSemester currentSemester;

    public SelectionServiceImpl(CourseService courseService, CourseMapper courseMapper,
                                StudentMapper studentMapper, CurrentSemester currentSemester) {
        this.courseService = courseService;
        this.courseMapper = courseMapper;
        this.studentMapper = studentMapper;
        this.currentSemester = currentSemester;
    }

    /** 并发控制:锁定学生行,串行化同一学生的并发选课(冲突/学分上限校验在锁内生效) */
    private void lockStudent(Long studentId) {
        studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getId, studentId)
                .last("FOR UPDATE"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void selectCourse(Long studentId, Long courseId) {
        doSelect(studentId, courseId, false);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void selectCourseWithOverride(Long studentId, Long courseId) {
        doSelect(studentId, courseId, true);
    }

    /**
     * 选课主逻辑：
     * allowOverCapacity=false 为正常选课（容量满拒绝）；
     * true 为补选审批通过后的越权选入（仍校验重复/冲突/学分上限）。
     */
    private void doSelect(Long studentId, Long courseId, boolean allowOverCapacity) {
        // 学生行锁:同一学生并发选课串行执行
        lockStudent(studentId);
        courseMapper.lockOffering(courseId);
        if (courseMapper.lockedCancellation(courseId).isPresent()) throw new IllegalArgumentException("该课程已停开");
        Course course = courseService.getById(courseId);
        if (course == null) {
            throw new RuntimeException("课程不存在");
        }
        if (!currentSemester.isCurrent(course.getSemester())) {
            throw new RuntimeException("只能选择当前学期（" + currentSemester.value() + "）的课程");
        }
        // 重复选课检查(T-0.8a):必须先于容量检查。已选过的课若此刻恰好满员,
        // 报「容量已满」会误导学生去抢容量,语义应落在「已选过」
        // 退课是软删(status=0),同一门课受 uk_student_course 约束只有一条记录:
        // 取"那一条"后判断——在修即重复选课,已退则允许复活,不新增行
        Selection existing = getOne(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, studentId)
                .eq(Selection::getCourseId, courseId)
                .last("FOR UPDATE"));
        if (existing != null && !isDropped(existing)) {
            throw new RuntimeException("已选过该课程");
        }
        // 容量检查(T-0.8b):capacity 为 NULL 时不能直接拆箱(Integer->int)否则 NPE,
        // 未配置容量时，不允许直接选课或通过补选绕过核对。
        int selectedCount = course.getSelectedCount() == null ? 0 : course.getSelectedCount();
        if (course.getCapacity() == null) throw new IllegalArgumentException("容量待核实，暂不可选");
        int capacity = course.getCapacity();
        if (!allowOverCapacity && selectedCount >= capacity) {
            throw new RuntimeException("课程容量已满");
        }
        // 时间冲突检查(T-2.5 同类 N+1):一次批量取回已选课程,不再逐条 getById
        // 时间冲突与学分上限只统计在修课程(已退课不占名额,也不计入冲突)
        List<Selection> mine = list(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, studentId)
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE));
        Map<Long, Course> mineCourses = batchGetCourses(mine);
        var timetable = new TeachingTimetable(courseMapper, mineCourses.keySet(), List.of(courseId));
        double totalCredit = 0;
        for (Selection s : mine) {
            Course c = mineCourses.get(s.getCourseId());
            if (c == null) {
                continue;
            }
            // 历史学期课程不计入本学期时间冲突/学分上限
            if (!currentSemester.isCurrent(c.getSemester())) {
                continue;
            }
            if (timetable.overlaps(c, course)) {
                throw new RuntimeException("与已选课程「" + c.getName() + "」时间冲突");
            }
            if (c.getCredit() != null) {
                totalCredit += c.getCredit();
            }
        }
        // 学分上限检查
        double newCredit = course.getCredit() == null ? 0 : course.getCredit();
        if (totalCredit + newCredit > MAX_CREDIT) {
            throw new RuntimeException("超出学分上限(" + MAX_CREDIT + "学分)");
        }
        // 创建选课记录
        Selection selection = new Selection();
        selection.setStudentId(studentId);
        selection.setCourseId(courseId);
        selection.setScoreType("normal");
        selection.setStatus(1);
        // 容量原子扣减(CAS):正常选课要求 selected_count < capacity;
        // 补选越权只做自增,不再限制容量(审批链已包含教务备案)
        LambdaUpdateWrapper<Course> update = new LambdaUpdateWrapper<Course>()
                .setSql("selected_count = selected_count + 1")
                .eq(Course::getId, courseId);
        if (!allowOverCapacity) {
            update.apply("selected_count < capacity");
        }
        int updated = courseMapper.update(null, update);
        if (updated == 0) {
            throw new RuntimeException("课程容量已满");
        }
        if (existing != null) {
            // 复活原记录:复用同一行,不新增(uk_student_course 不允许同课两条)
            boolean revived = update(new LambdaUpdateWrapper<Selection>()
                    .eq(Selection::getId, existing.getId())
                    .eq(Selection::getStatus, Selection.STATUS_DROPPED)
                    .set(Selection::getStatus, Selection.STATUS_ACTIVE)
                    .set(Selection::getSelectTime, LocalDateTime.now()));
            if (!revived) {
                throw new RuntimeException("选课记录已被并发修改，请重试");
            }
            return;
        }
        try {
            save(selection);
        } catch (DuplicateKeyException e) {
            // 唯一索引 uk_student_course 兜底:并发重复选课保护
            throw new RuntimeException("已选过该课程");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void dropCourse(Long studentId, Long courseId) {
        // 行锁读取在修记录:与 enterScore 的 FOR UPDATE 互斥,
        // 避免「退课前检查 score==null」与「并发录分」之间的检查-使用竞态
        Selection selection = getOne(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, studentId)
                .eq(Selection::getCourseId, courseId)
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE)
                .last("FOR UPDATE"));
        if (selection == null) {
            throw new RuntimeException("未选该课程");
        }
        Course course = courseService.getById(courseId);
        if (course == null) {
            throw new RuntimeException("课程不存在");
        }
        if (!currentSemester.isCurrent(course.getSemester())) {
            throw new RuntimeException("只能退当前学期（" + currentSemester.value() + "）的课程");
        }
        if (selection.getScore() != null) {
            throw new RuntimeException("《" + course.getName() + "》已录入成绩，不能退课");
        }
        // 软删:CAS 置 status=0(已退)。影响 0 行说明并发下已被退课,
        // 此时不能再回补容量,否则一次退课会被重复扣减名额
        boolean dropped = update(new LambdaUpdateWrapper<Selection>()
                .eq(Selection::getId, selection.getId())
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE)
                .set(Selection::getStatus, Selection.STATUS_DROPPED));
        if (!dropped) {
            throw new RuntimeException("未选该课程");
        }
        // 已选人数原子减一(不小于0)
        courseMapper.update(null, new LambdaUpdateWrapper<Course>()
                .setSql("selected_count = GREATEST(selected_count - 1, 0)")
                .eq(Course::getId, courseId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void enterScore(Long selectionId, BigDecimal score, String scoreType) {
        // 行锁读取(T-0.10):与 dropCourse 的 FOR UPDATE 互斥,
        // 保证「读选课记录 → 校验 → 写成绩」期间记录不被并发退课删掉
        Selection selection = getOne(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getId, selectionId)
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE)
                .last("FOR UPDATE"));
        if (selection == null) {
            throw new RuntimeException("选课记录不存在或已退课");
        }
        if (score == null || score.doubleValue() < 0 || score.doubleValue() > 100) {
            throw new RuntimeException("成绩必须在 0 到 100 之间");
        }
        String type = scoreType == null || scoreType.isBlank() ? "normal" : scoreType;
        if (!Set.of("normal", "retake", "rebuild").contains(type)) {
            throw new RuntimeException("不支持的成绩类型：" + type);
        }
        // 已录成绩保护(T-0.9):同分同类型视为重复提交(幂等放行),其余一律拒绝,
        // 杜绝「老师误操作静默覆盖历史成绩」
        if (selection.getScore() != null) {
            String oldType = selection.getScoreType() == null ? "normal" : selection.getScoreType();
            if (selection.getScore().compareTo(score) == 0 && oldType.equals(type)) {
                return;
            }
            throw new RuntimeException("该成绩已录入（"
                    + selection.getScore().stripTrailingZeros().toPlainString()
                    + " 分）。如需更正，须由任课教师线下提交成绩更正申请（系统当前未开放自助改分）。");
        }
        selection.setScore(score);
        selection.setScoreType(type);
        // 影响行数校验(T-0.10):记录被并发删除时 UPDATE 影响 0 行,不能当作录入成功
        if (!updateById(selection)) {
            throw new RuntimeException("选课记录已不存在，成绩录入失败");
        }
    }

    @Override
    public double getGpa(Long studentId) {
        List<Selection> records = list(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, studentId)
                .and(q -> q.eq(Selection::getStatus, Selection.STATUS_ACTIVE).or().isNull(Selection::getStatus))
                .isNotNull(Selection::getScore));
        if (records.isEmpty()) {
            return 0;
        }
        // N+1 修复(T-2.5):一次批量取回课程,替代逐条 courseService.getById
        Map<Long, Course> courseMap = batchGetCourses(records);
        double totalPoint = 0;
        double totalCredit = 0;
        for (Selection s : records) {
            Course c = courseMap.get(s.getCourseId());
            if (c == null || c.getCredit() == null || s.getScore() == null) {
                continue;
            }
            double credit = c.getCredit();
            totalCredit += credit;
            totalPoint += GradePoints.fromScore(s.getScore().doubleValue()) * credit;
        }
        return totalCredit == 0 ? 0 : totalPoint / totalCredit;
    }

    /** 批量取课程:按选课记录里的 courseId 去重后一次 listByIds,避免逐条查询 */
    private Map<Long, Course> batchGetCourses(List<Selection> selections) {
        if (selections == null || selections.isEmpty()) {
            return Map.of();
        }
        Set<Long> ids = selections.stream()
                .map(Selection::getCourseId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<Course> courses = courseService.listByIds(ids);
        if (courses == null || courses.isEmpty()) {
            return Map.of();
        }
        return courses.stream().collect(Collectors.toMap(Course::getId, c -> c, (a, b) -> a));
    }

    /** 是否已退课(软删)。历史数据 status 为 NULL 时按在修处理 */
    private static boolean isDropped(Selection selection) {
        return selection != null && Integer.valueOf(Selection.STATUS_DROPPED).equals(selection.getStatus());
    }

}
