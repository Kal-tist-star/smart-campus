package com.smartcampus.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.smartcampus.dto.AttendanceSignRequest;
import com.smartcampus.entity.Attendance;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Student;
import com.smartcampus.mapper.AttendanceMapper;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.service.AttendanceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 考勤实现：签到 upsert + 出勤率聚合 + 请假联动 */
@Service
public class AttendanceServiceImpl extends ServiceImpl<AttendanceMapper, Attendance>
        implements AttendanceService {

    private final SelectionMapper selectionMapper;
    private final StudentMapper studentMapper;
    private final CourseMapper courseMapper;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    public AttendanceServiceImpl(SelectionMapper selectionMapper, StudentMapper studentMapper,
                                 CourseMapper courseMapper, org.springframework.jdbc.core.JdbcTemplate db) {
        this.db=db;
        this.selectionMapper = selectionMapper;
        this.studentMapper = studentMapper;
        this.courseMapper = courseMapper;
    }

    private void checkLesson(Long course,LocalDate day,String section) {
        if (db.queryForList("select c.id from course c join campus_term t on t.semester=c.semester where c.id=? for share",course).isEmpty()) return;
        if (db.queryForList("select course_id from teaching_session where active and course_id=? and actual_date=? and section=? for share",
                course,day,section).isEmpty()) throw new IllegalArgumentException("该日节次无有效课次，请刷新实际课表");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int sign(Long courseId, LocalDate attendDate, String section,
                    List<AttendanceSignRequest.Record> records) {
        if (courseId == null) {
            throw new RuntimeException("请选择课程");
        }
        if (attendDate == null) {
            throw new RuntimeException("请选择上课日期");
        }
        if (records == null || records.isEmpty()) {
            throw new RuntimeException("考勤名单为空，无法提交");
        }
        Course course = courseMapper.selectById(courseId);
        if (course == null) {
            throw new RuntimeException("课程不存在");
        }
        String sec = normalizeSection(section, course);
        checkLesson(courseId,attendDate,sec);
        var enrolled=db.queryForList("select student_id from selection where course_id=? and status=1 for share",Long.class,courseId);
        int affected = 0;
        for (AttendanceSignRequest.Record record : records) {
            if (record == null || record.getStudentId() == null) {
                continue;
            }
            if (!enrolled.contains(record.getStudentId())) throw new IllegalArgumentException("选课名单已变化，请刷新");
            String status = normalizeStatus(record.getStatus());
            upsert(record.getStudentId(), courseId, attendDate, sec, status, record.getRemark());
            affected++;
        }
        return affected;
    }

    @Override
    public List<Map<String, Object>> byCourse(Long courseId, LocalDate date, String section) {
        if (courseId == null) {
            throw new RuntimeException("请选择课程");
        }
        LocalDate day = date == null ? LocalDate.now() : date;
        checkLesson(courseId,day,section);
        List<Selection> selections = selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getCourseId, courseId)
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE)
                .orderByAsc(Selection::getStudentId));
        Map<Long, Student> students = loadStudents(selections.stream()
                .map(Selection::getStudentId).toList());

        // 指定节次时只回填本节；旧客户端未传节次时保留原有按日查询。
        List<Attendance> records = list(new LambdaQueryWrapper<Attendance>()
                .eq(Attendance::getCourseId, courseId)
                .eq(Attendance::getAttendDate, day)
                .eq(section != null, Attendance::getSection, section == null ? null : section.trim())
                .orderByAsc(Attendance::getId));
        Map<Long, Attendance> latest = new HashMap<>();
        for (Attendance a : records) {
            latest.put(a.getStudentId(), a);
        }

        List<Map<String, Object>> result = new ArrayList<>();
        for (Selection s : selections) {
            Student stu = students.get(s.getStudentId());
            Attendance a = latest.get(s.getStudentId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("studentId", s.getStudentId());
            row.put("studentNo", stu == null ? "" : stu.getStudentNo());
            row.put("studentName", stu == null ? "" : stu.getName());
            row.put("status", a == null ? "" : a.getStatus());
            row.put("section", a == null ? "" : a.getSection());
            row.put("remark", a == null ? "" : a.getRemark());
            result.add(row);
        }
        return result;
    }

    @Override
    public List<Map<String, Object>> mine(Long studentId, Long courseId) {
        if (studentId == null) {
            throw new RuntimeException("当前账号未绑定学生信息");
        }
        List<Selection> selections = selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, studentId)
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE)
                .orderByAsc(Selection::getCourseId));
        Set<Long> courseIds = new LinkedHashSet<>(selections.stream()
                .map(Selection::getCourseId).toList());
        if (courseId != null) {
            courseIds.retainAll(Set.of(courseId));
        }
        if (courseIds.isEmpty()) {
            return List.of();
        }
        Map<Long, Course> courses = new HashMap<>();
        for (Course c : courseMapper.selectBatchIds(courseIds)) {
            courses.put(c.getId(), c);
        }
        List<Attendance> records = list(new LambdaQueryWrapper<Attendance>()
                .eq(Attendance::getStudentId, studentId)
                .in(Attendance::getCourseId, courseIds));

        Map<Long, int[]> counter = new HashMap<>();
        for (Attendance a : records) {
            int[] c = counter.computeIfAbsent(a.getCourseId(), k -> new int[3]);
            addStatus(c, a.getStatus());
        }

        List<Map<String, Object>> result = new ArrayList<>();
        for (Long id : courseIds) {
            Course course = courses.get(id);
            int[] c = counter.getOrDefault(id, new int[3]);
            result.add(rateRow(id, course == null ? "" : course.getName(), c));
        }
        return result;
    }

    @Override
    public List<Map<String, Object>> stats(Long courseId) {
        if (courseId == null) {
            throw new RuntimeException("请选择课程");
        }
        List<Selection> selections = selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getCourseId, courseId)
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE)
                .orderByAsc(Selection::getStudentId));
        Map<Long, Student> students = loadStudents(selections.stream()
                .map(Selection::getStudentId).toList());
        List<Attendance> records = list(new LambdaQueryWrapper<Attendance>()
                .eq(Attendance::getCourseId, courseId));

        Map<Long, int[]> counter = new HashMap<>();
        for (Attendance a : records) {
            int[] c = counter.computeIfAbsent(a.getStudentId(), k -> new int[3]);
            addStatus(c, a.getStatus());
        }

        List<Map<String, Object>> result = new ArrayList<>();
        for (Selection s : selections) {
            Student stu = students.get(s.getStudentId());
            int[] c = counter.getOrDefault(s.getStudentId(), new int[3]);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("studentId", s.getStudentId());
            row.put("studentNo", stu == null ? "" : stu.getStudentNo());
            row.put("studentName", stu == null ? "" : stu.getName());
            row.put("present", c[0]);
            row.put("absent", c[1]);
            row.put("leave", c[2]);
            row.put("total", c[0] + c[1] + c[2]);
            row.put("rate", rate(c));
            result.add(row);
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int markLeave(Long studentId, Long courseId, LocalDate dateStart, LocalDate dateEnd,
                         String section, String remark) {
        if (studentId == null || courseId == null || dateStart == null) {
            return 0;
        }
        Course course = courseMapper.selectById(courseId);
        if (course == null) {
            return 0;
        }
        LocalDate end = dateEnd == null || dateEnd.isBefore(dateStart) ? dateStart : dateEnd;
        String sec = normalizeSection(section, course);
        Integer weekday = course.getWeekday();
        String note = remark == null || remark.isBlank() ? "请假审批通过" : remark;

        int affected = 0;
        LocalDate day = dateStart;
        while (!day.isAfter(end)) {
            // 只标记课程实际上课的那一天；课程未配置星期时按请假区间全标
            boolean isClassDay = weekday == null || weekday <= 0
                    || day.getDayOfWeek().getValue() == weekday;
            if (isClassDay) {
                upsert(studentId, courseId, day, sec, Attendance.STATUS_LEAVE, note);
                affected++;
            }
            day = day.plusDays(1);
        }
        if (affected == 0) {
            // 请假区间没有落在上课日：至少标记起始日，保证审批结果在考勤里留痕
            upsert(studentId, courseId, dateStart, sec, Attendance.STATUS_LEAVE, note);
            affected = 1;
        }
        return affected;
    }

    private void upsert(Long studentId, Long courseId, LocalDate day, String section,
                        String status, String remark) {
        Attendance exists = getOne(new LambdaQueryWrapper<Attendance>()
                .eq(Attendance::getStudentId, studentId)
                .eq(Attendance::getCourseId, courseId)
                .eq(Attendance::getAttendDate, day)
                .eq(Attendance::getSection, section)
                .last("limit 1"), false);
        if (exists == null) {
            Attendance a = new Attendance();
            a.setStudentId(studentId);
            a.setCourseId(courseId);
            a.setAttendDate(day);
            a.setSection(section);
            a.setStatus(status);
            a.setRemark(remark);
            a.setCreatedAt(LocalDateTime.now());
            baseMapper.insert(a);
        } else {
            exists.setStatus(status);
            exists.setRemark(remark);
            baseMapper.updateById(exists);
        }
    }

    private Map<Long, Student> loadStudents(List<Long> studentIds) {
        if (studentIds == null || studentIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Student> map = new HashMap<>();
        for (Student s : studentMapper.selectList(new LambdaQueryWrapper<Student>()
                .in(Student::getId, studentIds))) {
            map.put(s.getId(), s);
        }
        return map;
    }

    private void addStatus(int[] counter, String status) {
        if (Attendance.STATUS_ABSENT.equals(status)) {
            counter[1]++;
        } else if (Attendance.STATUS_LEAVE.equals(status)) {
            counter[2]++;
        } else {
            counter[0]++;
        }
    }

    private Map<String, Object> rateRow(Long courseId, String courseName, int[] counter) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("courseId", courseId);
        row.put("courseName", courseName);
        row.put("present", counter[0]);
        row.put("absent", counter[1]);
        row.put("leave", counter[2]);
        row.put("total", counter[0] + counter[1] + counter[2]);
        row.put("rate", rate(counter));
        return row;
    }

    /** 出勤率 = 出勤次数 / 总次数，保留 4 位小数 */
    private double rate(int[] counter) {
        int total = counter[0] + counter[1] + counter[2];
        if (total == 0) {
            return 0D;
        }
        return Math.round(counter[0] * 10000D / total) / 10000D;
    }

    private String normalizeSection(String section, Course course) {
        if (section != null && !section.isBlank()) {
            return section.trim();
        }
        if (course != null && course.getSectionStart() != null) {
            if (course.getSectionEnd() != null && !course.getSectionEnd().equals(course.getSectionStart())) {
                return course.getSectionStart() + "-" + course.getSectionEnd();
            }
            return String.valueOf(course.getSectionStart());
        }
        return "";
    }

    private String normalizeStatus(String status) {
        if (Attendance.STATUS_ABSENT.equals(status) || Attendance.STATUS_LEAVE.equals(status)) {
            return status;
        }
        return Attendance.STATUS_PRESENT;
    }
}
