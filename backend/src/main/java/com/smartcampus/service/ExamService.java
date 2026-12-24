package com.smartcampus.service;

import com.smartcampus.common.ForbiddenException;
import com.smartcampus.config.CurrentSemester;
import com.smartcampus.dto.ApprovalDraft;
import com.smartcampus.dto.ApproverInfo;
import com.smartcampus.service.ApprovalRoutingService.ResolvedDraft;
import com.smartcampus.service.ApprovalRoutingService.StepPlan;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ExamService {
    static final ZoneId SCHOOL = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate db;
    private final CurrentSemester term;

    public record Session(String batch, String kind, Long courseId, String campus, String room,
                          LocalDateTime startsAt, LocalDateTime endsAt, LocalDateTime deadline,
                          String channel, List<String> students, boolean unscheduled) {}
    public record Clash(String first, String second, LocalDateTime start, LocalDateTime end, long minutes, LocalDateTime earliest, LocalDateTime latest) {}
    public record Check(List<String> errors, List<Clash> conflicts, boolean published) {}

    static Clash overlap(String first, String second, LocalDateTime a, LocalDateTime b,
                         LocalDateTime c, LocalDateTime d) {
        if (a == null || b == null || c == null || d == null) return null;
        LocalDateTime start = a.isAfter(c) ? a : c;
        LocalDateTime end = b.isBefore(d) ? b : d;
        return start.isBefore(end) ? new Clash(first, second, start, end, Duration.between(start, end).toMinutes(), a.isBefore(c)?a:c, b.isAfter(d)?b:d) : null;
    }

    private boolean blank(String value) { return value == null || value.isBlank(); }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Check check(List<Session> rows, boolean publish) {
        if (rows == null || rows.isEmpty() || rows.size() > 100) throw new IllegalArgumentException("请输入 1 至 100 个场次");
        List<String> errors = new ArrayList<>();
        List<Clash> clashes = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Map<String, List<Session>> byStudent = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (publish && db.queryForList("select id from sys_user where role='ADMIN' order by id for update").isEmpty())
            throw new ForbiddenException("无可用教务员账号");
        for (Session row : rows) {
            if (row == null) { errors.add("存在空场次"); continue; }
            String label = row.batch() + " #" + row.courseId();
            if (blank(row.batch()) || row.courseId() == null || row.students() == null || row.students().isEmpty()
                    || !List.of("期末","补考","缓考","重修").contains(String.valueOf(row.kind()))) {
                errors.add(label + " 缺少批次、类型、教学班或考生");
                continue;
            }
            if (!seen.add(label) || db.queryForObject("select count(*) from exam_session where semester=? and batch=? and course_id=?",
                    Integer.class,term.value(),row.batch(),row.courseId()) != 0) errors.add(label + " 重复场次");
            if (row.unscheduled() ? (row.startsAt()!=null || row.endsAt()!=null || row.deadline()!=null)
                    : (row.startsAt()==null || row.endsAt()==null || !row.startsAt().isBefore(row.endsAt())
                    || blank(row.campus()) || blank(row.room())
                    || (row.deadline()!=null && !row.deadline().toLocalDate().equals(row.startsAt().toLocalDate().minusDays(1))))) {
                errors.add(label + " 请核对时间、考场和考前一天的受理时点，未定场需单独标记");
                continue;
            }
            Set<String> roster = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (String no : row.students()) {
                if (blank(no) || !roster.add(no)) { errors.add(label + " 重复或空考生"); continue; }
                if (db.queryForObject("""
                        select count(*) from selection s join student st on st.id=s.student_id join course c on c.id=s.course_id
                        where st.student_no=? and s.course_id=? and s.status=1 and c.semester=?
                        """,Integer.class,no,row.courseId(),term.value()) != 1) {
                    errors.add(label + " 考生 " + no + " 不在本学期该教学班");
                    continue;
                }
                List<Session> prior = byStudent.computeIfAbsent(no, key -> db.query("""
                        select e.* from exam_session e join exam_candidate x on x.exam_id=e.id join student s on x.student_id=s.id
                        where e.published=1 and s.student_no=? and e.semester=?
                        """,(rs,i) -> new Session(rs.getString("batch"),null,rs.getLong("course_id"),null,null,
                        rs.getObject("starts_at",LocalDateTime.class),rs.getObject("ends_at",LocalDateTime.class),
                        null,null,null,false),key,term.value()));
                for (Session other : prior) {
                    Clash clash = overlap(no + " · " + other.batch() + " #" + other.courseId(), label,
                            other.startsAt(),other.endsAt(),row.startsAt(),row.endsAt());
                    if (clash != null) clashes.add(clash);
                }
                prior.add(row);
            }
        }
        boolean allowed = publish && errors.isEmpty() && clashes.isEmpty();
        if (allowed) for (Session row : rows) {
            db.update("""
                    insert into exam_session(semester,batch,kind,course_id,campus,room,starts_at,ends_at,deadline,channel,published)
                    values(?,?,?,?,?,?,?,?,?,?,1)
                    """,term.value(),row.batch(),row.kind(),row.courseId(),row.campus(),row.room(),
                    row.startsAt(),row.endsAt(),row.deadline(),row.channel());
            Long id = db.queryForObject("select last_insert_id()",Long.class);
            for (String no : row.students()) {
                if (db.update("insert into exam_candidate(exam_id,student_id) select ?,id from student where student_no=?",id,no)!=1)
                    throw new IllegalArgumentException("名单变化，请重新核对");
            }
        }
        return new Check(errors, clashes, allowed);
    }

    Long student(String username) {
        List<Long> ids = db.queryForList("""
                select s.id from student s join sys_user u on s.student_no=u.username
                where u.role='STUDENT' and u.status=1 and u.username=?
                """,Long.class,username);
        if (ids.size()!=1) throw new ForbiddenException("仅学生账号可查询本人事项");
        return ids.get(0);
    }

    record Policy(String version, String source, String paragraph, String excerpt, String audience,
                  LocalDate from, LocalDate to, String reviewer) {}

    Policy policy() {
        List<Policy> policies = db.query("""
                select * from academic_policy where semester=? and audience='在籍考生' and published=1 and ? between valid_from and valid_to
                """,(r,i) -> new Policy(r.getString("version"),r.getString("source_url"),r.getString("paragraph"),
                r.getString("excerpt"),r.getString("audience"),r.getObject("valid_from",LocalDate.class),
                r.getObject("valid_to",LocalDate.class),r.getString("reviewer")),term.value(),LocalDate.now(SCHOOL));
        return policies.size()==1 ? policies.get(0) : null;
    }

    public record Exam(long id, String batch, String kind, long courseId, String name, String campus, String room,
                       LocalDateTime start, LocalDateTime end, LocalDate dateLimit, LocalDateTime deadline,
                       String channel, int version, String status, String manual, List<StepPlan> chain) {}

    List<Exam> exams(long studentId, Policy policy) {
        return db.query("""
                select e.*,c.name,u.id tid,u.real_name teacher,v.id rid,v.real_name reviewer,
                 (select a.status from approval_request a where a.student_id=x.student_id and a.type='DEFER'
                   and json_extract(a.payload_json,'$.examId')=e.id order by a.id desc limit 1) state
                from exam_candidate x join exam_session e on x.exam_id=e.id join course c on c.id=e.course_id
                left join teacher t on t.id=c.teacher_id
                left join sys_user u on u.username=t.teacher_no and u.role='TEACHER' and u.status=1
                left join exam_office o on o.course_id=e.course_id
                left join teacher r on r.department_id=o.department_id and r.id=o.reviewer_id
                left join sys_user v on v.username=r.teacher_no and v.role='TEACHER' and v.status=1
                where x.student_id=? and e.published=1 and e.semester=? order by e.starts_at,e.id
                """,(rs,i) -> {
            LocalDateTime start = rs.getObject("starts_at",LocalDateTime.class);
            LocalDateTime deadline = rs.getObject("deadline",LocalDateTime.class);
            String channel = rs.getString("channel");
            LocalDate limit = start==null || policy==null ? null : start.toLocalDate().minusDays(1);
            long teacher=rs.getLong("tid"), reviewer=rs.getLong("rid");
            String manual = null;
            if (start==null || rs.getObject("ends_at")==null) manual="安排待公布";
            else if (policy==null || start.toLocalDate().isAfter(policy.to()) || start.toLocalDate().isBefore(policy.from()))
                manual="未能核对适用制度，请咨询教务处";
            else if (teacher==0 || reviewer==0 || teacher==reviewer) manual="任课教师或课程学院审核人待核实，请联系学院";
            else if (blank(channel)) manual="材料渠道待确认，请联系学院";
            else if (deadline==null || !deadline.toLocalDate().equals(limit)) manual="截止时刻待教务处确认，请线下办理";
            else if (!LocalDateTime.now(SCHOOL).isBefore(deadline)) manual="已过受理时间，请联系学院";
            List<StepPlan> chain = manual!=null ? List.of() : List.of(
                new StepPlan(1,"COURSE_TEACHER",teacher,rs.getString("teacher"),"任课教师"),
                new StepPlan(2,"COURSE_COLLEGE",reviewer,rs.getString("reviewer"),"课程所在学院"));
            if (limit == null || !limit.equals(deadline == null ? null : deadline.toLocalDate())) deadline = null;
            return new Exam(rs.getLong("id"),rs.getString("batch"),rs.getString("kind"),rs.getLong("course_id"),
                    rs.getString("name"),rs.getString("campus"),rs.getString("room"),start,rs.getObject("ends_at",LocalDateTime.class),
                    limit,deadline,channel,rs.getInt("version"),rs.getString("state"),manual,chain);
        },studentId,term.value());
    }

    public Map<String,Object> calendar(String username) {
        Long id = student(username);
        Policy rule = policy();
        List<Exam> list = exams(id,rule);
        List<Clash> conflicts = new ArrayList<>();
        for (Exam a:list) for (Exam b:list) if (a.id()<b.id()) {
            Clash clash=overlap(a.name(),b.name(),a.start(),a.end(),b.start(),b.end());
            if (clash!=null) conflicts.add(clash);
        }
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("semester",term.value());
        result.put("computedAt",LocalDateTime.now(SCHOOL));
        result.put("policy",rule);
        result.put("exams",list);
        result.put("conflicts",conflicts);
        return result;
    }

    ResolvedDraft defer(long studentId, Long examId, String reason, boolean submitted) {
        Policy rule=policy();
        Exam e=exams(studentId,rule).stream().filter(x -> Objects.equals(x.id(),examId)).findFirst()
                .orElseThrow(() -> new ForbiddenException("仅能申请本人已发布场次"));
        if (e.manual()!=null) throw new IllegalArgumentException(e.manual());
        if ("APPROVED".equals(e.status()) || (!submitted && "PENDING".equals(e.status())))
            throw new IllegalArgumentException("已有缓考申请，请查看回执");
        ApprovalDraft draft=new ApprovalDraft();
        draft.setType("DEFER");
        draft.setTitle("缓考申请 · " + e.name() + " #" + e.id());
        draft.setReason(reason);
        draft.setPolicy(rule.excerpt() + " · " + rule.version());
        draft.setImpact("仅本场考试，终审后登记缓考。普通请假须另办");
        draft.setApprovers(e.chain().stream().map(a -> new ApproverInfo(a.roleLabel(),a.approverName())).toList());
        Map<String,Object> p=draft.getPayload();
        p.put("examId",e.id());
        p.put("courseId",e.courseId());
        p.put("examTime",e.start().toString());
        p.put("examEnd",e.end().toString());
        p.put("room",e.campus()+" · "+e.room());
        p.put("deadline",e.deadline().toString());
        p.put("channel",e.channel());
        p.put("version",e.version());
        p.put("ruleVersion",rule.version());
        p.put("ruleSource",rule.source());
        p.put("ruleParagraph",rule.paragraph());
        p.put("semester",term.value());
        return new ResolvedDraft(draft,e.chain());
    }
}
