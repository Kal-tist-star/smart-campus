package com.smartcampus.service;

import com.smartcampus.config.CurrentSemester;
import com.smartcampus.dto.ApprovalSubmitRequest;
import com.smartcampus.entity.ApprovalRequest;
import com.smartcampus.service.ApprovalRoutingService.ResolvedDraft;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
@RequiredArgsConstructor
public class LeaveImpactService {
    private final JdbcTemplate db;
    private final ExamService exams;
    private final CurrentSemester term;
    private final ApprovalRoutingService routing;
    @Value("${app.exam-enabled:true}")
    private boolean enabled;

    public record Lesson(long courseId, String name, LocalDate date, String section, String room, int version) {}
    public record Impact(String semester, LocalDate startDate, LocalDate endDate, LocalDateTime computedAt,
                         List<Lesson> lessons, List<ExamService.Exam> exams, ExamService.Policy policy,
                         List<String> issues, List<String> overlaps, List<String> approvers, String leaveRule) {}

    public Impact impact(String username, LocalDate start, LocalDate end) {
        if (!enabled) throw new IllegalArgumentException("考务联动已关闭，请线下核对");
        Long id=exams.student(username);
        if (start==null || end==null || start.isBefore(LocalDate.now(ExamService.SCHOOL)) || end.isBefore(start)
                || ChronoUnit.DAYS.between(start,end)>=30) throw new IllegalArgumentException("请选择从今天起的 1 至 30 天");
        List<String> issues=new ArrayList<>();
        List<Lesson> lessons=List.of();
        List<ExamService.Exam> list=List.of();
        ExamService.Policy policy=null;
        List<String> approvers=List.of(), overlaps=List.of();
        String rule="";
        try {
            if (db.queryForObject("select count(*) from teaching_day where semester=? and actual_date between ? and ?",
                    Long.class,term.value(),start,end)!=ChronoUnit.DAYS.between(start,end)+1)
                issues.add("部分日期未导入教学日历，课次不完整");
            lessons=db.query("""
                    select l.*,if(o.campus is null,d.version,coalesce(v.version,1)) version,c.name from teaching_session l join course c on c.id=l.course_id
                    join teaching_day d on d.actual_date=l.actual_date and d.semester=c.semester
                    left join session_origin o on o.course_id=l.course_id and o.actual_date=l.actual_date and o.section=l.section
                    left join campus_day v on v.semester=c.semester and v.campus=o.campus and v.actual_date=l.actual_date
                    join selection s on s.course_id=c.id and s.status=1
                    where s.student_id=? and c.semester=? and l.active=1 and l.actual_date between ? and ?
                    order by l.actual_date,l.section,c.id
                    """,(r,i) -> new Lesson(r.getLong("course_id"),r.getString("name"),r.getObject("actual_date",LocalDate.class),
                    r.getString("section"),r.getString("room"),r.getInt("version")),id,term.value(),start,end);
        } catch (DataAccessException ex) { issues.add("未能核对课次，请重试"); }
        try {
            policy=exams.policy();
            if (policy==null) issues.add("未能核对适用制度，请联系教务处");
        } catch (DataAccessException ex) { issues.add("未能核对制度"); }
        try {
            list=exams.exams(id,policy).stream().filter(x -> x.start()==null || x.end()==null ||
                    (x.start().isBefore(end.plusDays(1).atStartOfDay()) && x.end().isAfter(start.atStartOfDay()))).toList();
        } catch (DataAccessException ex) { issues.add("未能核对考试，请重试"); }
        try {
            var draft=routing.buildDraft(username,"LEAVE",Map.of("startDate",start,"endDate",end),"预览");
            rule=draft.getPolicy();
            approvers=draft.getApprovers().stream().map(a -> a.getRole()+" · "+a.getName()).toList();
            overlaps=db.queryForList("""
                    select concat(request_no,' · ',title) from approval_request where student_id=? and type='LEAVE'
                    and status in ('PENDING','APPROVED') and payload_json->>'$.startDate'<=? and payload_json->>'$.endDate'>=?
                    """,String.class,id,end.toString(),start.toString());
        } catch (RuntimeException ex) { issues.add("未能核对请假审批链或已申请区间"); }
        return new Impact(term.value(),start,end,LocalDateTime.now(ExamService.SCHOOL),lessons,list,policy,
                issues,overlaps,approvers,rule);
    }

    ResolvedDraft resolve(String username, long studentId, ApprovalSubmitRequest req, boolean inReview) {
        String reason=req.getReason()==null || req.getReason().isBlank() ? "（待填写）" : req.getReason();
        if ("DEFER".equals(req.getType())) {
            if (!enabled) throw new IllegalArgumentException("考务联动已关闭");
            return exams.defer(studentId,req.getExamId(),reason,inReview);
        }
        Map<String,Object> payload=new LinkedHashMap<>();
        Impact impact=null;
        if ("LEAVE".equals(req.getType())) {
            impact=impact(username,req.getStartDate(),req.getEndDate());
            if (!impact.issues().isEmpty()) throw new IllegalArgumentException(String.join("，",impact.issues())+"，请联系教务处");
            payload.put("startDate",req.getStartDate());
            payload.put("endDate",req.getEndDate());
        } else {
            if (req.getCourseId()!=null) payload.put("courseId",req.getCourseId());
            if (req.getCourseName()!=null) payload.put("courseName",req.getCourseName());
        }
        ResolvedDraft resolved=routing.buildResolved(username,req.getType(),payload,reason);
        Map<String,Object> p=resolved.draft().getPayload();
        if (impact!=null) {
            p.put("semester",impact.semester());
            p.put("ruleVersion",impact.policy().version());
            p.put("ruleSource",impact.policy().source());
            p.put("ruleParagraph",impact.policy().paragraph());
            p.put("lessons",impact.lessons());
            // 另一个申请的办理状态不影响当前请假的有效性。
            p.put("exams",impact.exams().stream().map(e -> Arrays.asList(e.id(),e.version(),e.name(),e.start(),e.end(),e.room(),e.deadline())).toList());
            // 跨校区共用教学日，变更仅影响本人在修课程所属校区。
            p.put("calendar",db.queryForList("""
                    select if(a.campus is null,d.version,coalesce(v.version,1)) from teaching_day d
                    left join (select distinct c.semester,r.campus from course_period r join course c on c.id=r.course_id
                      join selection s on s.course_id=c.id and s.status=1 and s.student_id=?) a on a.semester=d.semester
                    left join campus_day v on v.semester=d.semester and v.actual_date=d.actual_date and v.campus=a.campus
                    where d.semester=? and d.actual_date between ? and ? order by d.actual_date,a.campus
                    """,Integer.class,studentId,term.value(),req.getStartDate(),req.getEndDate()));
            resolved.draft().setImpact("请假 "+p.get("days")+" 天，涉及 "+impact.lessons().size()+" 次课。已签到或修订记录交老师核对，考试资格不变");
        } else {
            p.put("seats",db.queryForMap("select capacity,selected_count from course where id=?",p.get("courseId")));
        }
        return resolved;
    }

    public void recordAttendance(ApprovalRequest request, List<Lesson> lessons, List<String> review) {
        for (Lesson lesson:lessons) {
            List<Long> old=db.queryForList("""
                    select id from attendance where student_id=? and course_id=? and attend_date=?
                    and (section=? or section is null or section='') for update
                    """,Long.class,request.getStudentId(),lesson.courseId(),lesson.date(),lesson.section());
            if (old.isEmpty()) {
                db.update("""
                        insert into attendance(student_id,course_id,attend_date,section,status,remark)
                        values(?,?,?,?,'leave',?)
                        """,request.getStudentId(),lesson.courseId(),lesson.date(),lesson.section(),"请假获批 "+request.getRequestNo());
            } else {
                review.add(lesson.date()+" "+lesson.name()+" "+lesson.section()+" 节");
            }
        }
    }
}
