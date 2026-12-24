package com.smartcampus.service;

import com.smartcampus.common.ForbiddenException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.ZoneId;
import java.util.*;

/** 阶段 D 共用的学籍、考核记录与在修事实读取。三类功能与助手工具都从这里取同一份数据。 */
@Service
@RequiredArgsConstructor
public class AcademicRegistry {
    static final ZoneId SCHOOL = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate db;

    public record Student(Long id, String no, String name, Long classId, String className, String classGrade,
                          Long majorId, String majorName, String level, String enrollYear, String graduateYear) {}
    public record CourseInfo(long id, String code, String name, String category, Double credit, String semester,
                             String scheduleTime, Integer capacity, Integer selectedCount) {}
    public record Enrollment(long selectionId, long courseId, String code, String name, String category, Double credit,
                             Integer status, String semester, String scheduleTime, Double score, String scoreType) {}

    /** 有效学籍由教务维护：层次、入学年级、毕业届缺项保持空值，不从学号猜测。 */
    public Student student(String username) {
        List<Student> rows = db.query("""
                select s.id,s.student_no,s.name,s.class_id,c.name class_name,c.grade class_grade,
                       coalesce(s.major_id,c.major_id) major_id,m.name major_name,
                       s.education_level,s.enroll_year,s.graduate_year
                from student s join sys_user u on u.username=s.student_no
                left join clazz c on c.id=s.class_id left join major m on m.id=coalesce(s.major_id,c.major_id)
                where s.student_no=? and u.role='STUDENT' and u.status=1
                """, (rs, i) -> new Student(rs.getLong("id"), rs.getString("student_no"), rs.getString("name"),
                rs.getObject("class_id", Long.class), rs.getString("class_name"), rs.getString("class_grade"),
                rs.getObject("major_id", Long.class), rs.getString("major_name"), rs.getString("education_level"),
                rs.getString("enroll_year"), rs.getString("graduate_year")), username);
        if (rows.size() != 1) throw new ForbiddenException("仅学生账号可查询本人学业记录");
        return rows.get(0);
    }

    public Map<Long, CourseInfo> courses(Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        String marks = String.join(",", Collections.nCopies(ids.size(), "?"));
        Map<Long, CourseInfo> out = new LinkedHashMap<>();
        for (CourseInfo c : db.query("select * from course where id in (" + marks + ")", (rs, i) -> new CourseInfo(
                rs.getLong("id"), code(rs.getString("course_code"), rs.getLong("id")), rs.getString("name"),
                rs.getString("course_category"), rs.getObject("credit", Double.class), rs.getString("semester"),
                rs.getString("schedule_time"), rs.getObject("capacity", Integer.class),
                rs.getObject("selected_count", Integer.class)), ids.toArray())) out.put(c.id(), c);
        return out;
    }

    /** 未登记稳定编号的教学班使用临时编号，与正式编号区分，避免同名课程被当作同一门课。 */
    public static String code(String code, long id) {
        return code == null || code.isBlank() ? "COURSE#" + id : code;
    }

    /**
     * 考核记录：显式 assessment_record 优先（普通/补考/重修/补修分别留痕）；
     * 没有显式记录的教学班退回 selection 的成绩与成绩类型，保持旧数据可用。
     */
    public List<AcademicRules.Attempt> attempts(long studentId) {
        List<AcademicRules.Attempt> out = new ArrayList<>();
        db.query("""
                select a.id,a.course_id,a.course_code,a.semester,a.kind,a.score,a.passed,a.source_note,
                       c.course_code c_code,c.course_category
                from assessment_record a join course c on c.id=a.course_id where a.student_id=? order by a.id
                """, rs -> {
            long id = rs.getLong("course_id");
            String code = rs.getString("course_code");
            out.add(new AcademicRules.Attempt(code == null || code.isBlank() ? code(rs.getString("c_code"), id) : code,
                    rs.getString("course_category"), rs.getString("semester"), rs.getString("kind"),
                    rs.getObject("score", Double.class), rs.getObject("passed", Boolean.class) != null
                    && rs.getBoolean("passed"), rs.getLong("id"), rs.getString("source_note"), id));
        }, studentId);
        db.query("""
                select s.id,s.course_id,s.score,s.score_type,c.course_code,c.course_category,c.semester
                from selection s join course c on c.id=s.course_id
                where s.student_id=? and s.score is not null
                  and not exists(select 1 from assessment_record a where a.student_id=s.student_id and a.course_id=s.course_id)
                order by s.id
                """, rs -> {
            String type = rs.getString("score_type");
            String kind = "retake".equals(type) ? "RESIT" : "rebuild".equals(type) ? "RETAKE" : "NORMAL";
            out.add(new AcademicRules.Attempt(code(rs.getString("course_code"), rs.getLong("course_id")),
                    rs.getString("course_category"), rs.getString("semester"), kind,
                    rs.getBigDecimal("score").doubleValue(), null, rs.getLong("id"), "selection#" + rs.getLong("id"), rs.getLong("course_id")));
        }, studentId);
        return out;
    }

    /** 在修：有效选课且尚无成绩。 */
    public List<Enrollment> enrollments(long studentId) {
        return db.query("""
                select s.id,s.course_id,s.status,s.score,s.score_type,c.course_code,c.name,c.course_category,c.credit,
                       c.semester,c.schedule_time
                from selection s join course c on c.id=s.course_id where s.student_id=? order by s.id
                """, (rs, i) -> new Enrollment(rs.getLong("id"), rs.getLong("course_id"),
                code(rs.getString("course_code"), rs.getLong("course_id")), rs.getString("name"),
                rs.getString("course_category"), rs.getObject("credit", Double.class), rs.getObject("status", Integer.class),
                rs.getString("semester"), rs.getString("schedule_time"), rs.getObject("score", Double.class),
                rs.getString("score_type")), studentId);
    }

    public Set<String> inProgressCodes(long studentId) {
        Set<String> codes = new LinkedHashSet<>();
        for (Enrollment e : enrollments(studentId))
            if (Integer.valueOf(1).equals(e.status()) && e.score() == null) codes.add(e.code());
        return codes;
    }

    /** 每个课程编号对应的教学班编号（来自选课与考核记录），用于查正式名单。 */
    public Map<String, List<Long>> courseIdsByCode(long studentId) {
        Map<String, List<Long>> out = new LinkedHashMap<>();
        for (var row : db.queryForList("""
                select c.id,c.course_code from selection s join course c on c.id=s.course_id where s.student_id=?
                union select c.id,c.course_code from assessment_record a join course c on c.id=a.course_id where a.student_id=?
                """, studentId, studentId))
            out.computeIfAbsent(code((String) row.get("course_code"), ((Number) row.get("id")).longValue()), k -> new ArrayList<>())
                    .add(((Number) row.get("id")).longValue());
        return out;
    }

    /** 按课程编号取学分（取首个登记的教学班），用于方案外学分与通识学分合计。 */
    public Map<String, Double> creditByCode(Collection<String> codes) {
        Map<String, Double> out = new HashMap<>();
        if (codes.isEmpty()) return out;
        String marks = String.join(",", Collections.nCopies(codes.size(), "?"));
        for (var row : db.queryForList("select course_code,id,credit from course where coalesce(course_code,concat('COURSE#',id)) in (" + marks + ") order by id", codes.toArray()))
            out.putIfAbsent(code((String) row.get("course_code"), ((Number) row.get("id")).longValue()),
                    row.get("credit") == null ? 0.0 : ((Number) row.get("credit")).doubleValue());
        return out;
    }
}
