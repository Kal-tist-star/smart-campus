package com.smartcampus.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcampus.config.CurrentSemester;
import com.smartcampus.util.ScheduleUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.*;
import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CalendarService {
    private final JdbcTemplate db;
    private final CurrentSemester semester;
    private final ObjectMapper json;
    private final NotificationService notifications;
    public record Term(String campus, LocalDate monday,int weeks,int version) {
        boolean includes(LocalDate date) {
            return date!=null && !date.isBefore(monday) && date.isBefore(monday.plusWeeks(weeks));
        }
    }
    public record Lesson(long courseId,String name,long teacherId,String section,String room,String campus,
                         LocalDate source,LocalDate date,int version) {
        String label() { return date+" "+name+" "+section+" 节"; }
    }
    public record Draft(String campus,LocalDate source,LocalDate target,Boolean stopSource,Boolean stopTarget,
                        String mode,Map<Long,String> rooms,Long undoId) {}
    public record Plan(Term term,List<Lesson> before,List<Lesson> after,List<String> conflicts,
                       List<String> review,List<Long> recipients,Map<LocalDate,Integer> days) {}
    public record Receipt(long id,int version) {}
    private static final String ACTUAL="""
            select c.id,c.name,c.teacher_id,l.section,l.room,o.campus,o.source_date,l.actual_date,if(o.campus is null,d.version,coalesce(v.version,1))
            from teaching_session l join course c on c.id=l.course_id
            join teaching_day d on d.semester=c.semester and d.actual_date=l.actual_date
            left join session_origin o on o.course_id=l.course_id and o.actual_date=l.actual_date and o.section=l.section
            left join campus_day v on v.semester=c.semester and v.campus=o.campus and v.actual_date=l.actual_date
            where l.active and c.semester=?
            """;
    private Lesson lesson(ResultSet r,int index) throws SQLException {
        return new Lesson(r.getLong(1),r.getString(2),r.getLong(3),r.getString(4),r.getString(5),r.getString(6),
                r.getObject(7,LocalDate.class),r.getObject(8,LocalDate.class),r.getInt(9));
    }
    @Transactional(readOnly=true)
    public Map<String,Object> schedule(String username,String role) {
        return Map.of("terms",terms(),"lessons",mine(username,role));
    }

    public List<Term> terms() {
        return db.query("select * from campus_term where semester=? order by campus",
                (r,i)->new Term(r.getString("campus"),r.getObject("monday",LocalDate.class),
                        r.getInt("weeks"),r.getInt("version")),semester.value());
    }
    public List<Map<String,Object>> history() {
        return db.queryForList("""
                select id,campus,version+1 version,published_at publishedAt,reviewer from calendar_change
                where semester=? and published_at is not null order by published_at desc,id desc
                """,semester.value());
    }
    public List<Lesson> mine(String username,String role) {
        String filter=switch(role) {
            case "TEACHER" -> " and c.teacher_id=(select id from teacher where teacher_no=?)";
            case "STUDENT" -> """
                     and exists(select 1 from selection s join student a on a.id=s.student_id
                     where s.course_id=c.id and s.status=1 and a.student_no=?)
                    """;
            case "ADMIN" -> " and ? is not null";
            default -> throw new IllegalArgumentException("请先登录");
        };
        return db.query(ACTUAL+filter+" order by l.actual_date,l.section,c.id",this::lesson,semester.value(),username);
    }

    private String encode(Object data) {
        try { return json.writeValueAsString(data); }
        catch(Exception e) { throw new IllegalStateException("校历快照生成失败",e); }
    }
    private <T> T read(Object data,Class<T> type) {
        try { return json.readValue(data.toString(),type); }
        catch(Exception e) { throw new IllegalArgumentException("校历快照已失效，请重新预览",e); }
    }
    private static void check(boolean ok,String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=3600000)
    public void purgeExpired() {
        db.update("delete from calendar_change where published_at is null and expires_at<now()");
    }

    @Transactional
    public Map<String,Object> preview(String user,Draft draft) {
        Plan plan=calculate(draft);
        String token=UUID.randomUUID().toString();
        if (plan.conflicts().isEmpty()) {
            String snapshot=encode(plan);
            db.update("""
                    insert into calendar_change(token,reviewer,semester,campus,version,draft,snapshot,fingerprint,expires_at)
                    values(?,?,?,?,?,?,?,sha2(?,256),date_add(now(),interval 10 minute))
                    """,token,user,semester.value(),draft.campus(),plan.term().version(),encode(draft),snapshot,snapshot);
        }
        return Map.of("plan",plan,"token",plan.conflicts().isEmpty()?token:"","semester",semester.value(),
                "computedAt",LocalDateTime.now(ExamService.SCHOOL));
    }

    private Plan calculate(Draft draft) {
        var t=terms().stream().filter(x -> x.campus().equals(draft.campus())).findFirst()
                .orElseThrow(()->new IllegalArgumentException("请选择当前学期校区"));
        boolean undo=draft.undoId()!=null, pause="PAUSE".equals(draft.mode());
        Draft d=draft;
        Plan previous=null;
        if (undo) {
            var rows=db.queryForList("""
                    select snapshot from calendar_change where id=? and semester=? and campus=?
                    and published_at is not null and version=?
                    """,draft.undoId(),semester.value(),t.campus(),t.version()-1);
            check(!rows.isEmpty(),"只能撤回该校区最近一次发布，请刷新");
            previous=read(rows.get(0).get("snapshot"),Plan.class);
        } else {
            check(pause || "SHIFT".equals(d.mode()),"请选择停课或调休补课");
            check(t.includes(d.target()),"请核对目标日与校区学期");
            if (!pause) {
                check(t.includes(d.source()) && !d.target().equals(d.source()),"请核对不同的来源日和目标日");
                check(d.stopSource()!=null,"来源日是否停课？");
                check(d.stopTarget()!=null,"目标日原课是否暂停？");
            }
        }
        Set<LocalDate> dates=new TreeSet<>();
        if (undo) dates.addAll(previous.days().keySet());
        else {
            dates.add(d.target());
            if (!pause && d.stopSource()) dates.add(d.source());
        }
        var days=new TreeMap<LocalDate,Integer>();
        var all=new ArrayList<Lesson>();
        for (var date:dates) {
            var versions=db.queryForList("""
                    select coalesce(v.version,1) from teaching_day d
                    left join campus_day v on v.semester=d.semester and v.actual_date=d.actual_date and v.campus=?
                    where d.semester=? and d.actual_date=?
                    """,Integer.class,t.campus(),semester.value(),date);
            check(!versions.isEmpty(),"请先补齐教学日历");
            days.put(date,versions.get(0));
            all.addAll(db.query(ACTUAL+" and l.actual_date=? order by l.section,c.id",this::lesson,semester.value(),date));
        }
        check(all.stream().noneMatch(x->x.campus()==null),"存在未认领校区的旧课次，请先核对来源");
        var before=all.stream().filter(x -> t.campus().equals(x.campus())).toList();
        List<Lesson> after=new ArrayList<>();
        if (undo) {
            for (var x:previous.before()) after.add(new Lesson(x.courseId(),x.name(),x.teacherId(),x.section(),
                    x.room(),x.campus(),x.source(),x.date(),days.get(x.date())));
        } else if (!pause) {
            if (!d.stopTarget()) before.stream().filter(x -> x.date().equals(d.target())).forEach(after::add);
            var mapped=db.query("""
                    select c.id,c.name,c.teacher_id,p.section,p.room,p.campus,p.source_date,?,?
                    from source_lesson p join course c on c.id=p.course_id
                    where p.semester=? and p.campus=? and p.source_date=? order by p.section,c.id
                    """,this::lesson,d.target(),days.get(d.target()),semester.value(),t.campus(),d.source());
            check(!mapped.isEmpty(),"来源教学日没有符合周次的固定课次");
            for (var x:mapped) {
                String room=d.rooms()==null?x.room():d.rooms().getOrDefault(x.courseId(),x.room());
                check(room!=null && !room.isBlank() && room.length()<=80,"请核对教室");
                after.add(new Lesson(x.courseId(),x.name(),x.teacherId(),x.section(),room.strip(),x.campus(),
                        x.source(),x.date(),x.version()));
            }
        }
        var affected=changes(before,after);
        check(!affected.isEmpty() || new HashSet<>(after).size()!=after.size(),"本次没有课次变化");
        var roster=new HashMap<Long,List<Long>>();
        var candidates=new ArrayList<>(after);
        all.stream().filter(x->!t.campus().equals(x.campus())).forEach(candidates::add);
        for (var x:candidates) roster.computeIfAbsent(x.courseId(),id -> db.queryForList(
                "select student_id from selection where course_id=? and status=1 order by student_id",Long.class,id));
        List<String> conflicts=new ArrayList<>(),review=new ArrayList<>();
        for (int i=0;i<after.size();i++) for (int k=i+1;k<candidates.size();k++) {
            var x=after.get(i);
            var y=candidates.get(k);
            if (!x.date().equals(y.date()) || !ScheduleUtils.conflicts("周一"+x.section()+"节","周一"+y.section()+"节")) continue;
            String pair=x.label()+" 与 "+y.name()+" "+y.section()+" 节";
            if (x.teacherId()==y.teacherId()) conflicts.add("教师冲突 · "+pair);
            if (x.campus().equals(y.campus()) && x.room()!=null && y.room()!=null && x.room().replaceAll("\\s","").equalsIgnoreCase(y.room().replaceAll("\\s","")))
                conflicts.add("教室冲突 · "+x.room()+" · "+pair);
            if (!Collections.disjoint(roster.get(x.courseId()),roster.get(y.courseId()))) conflicts.add("学生冲突 · "+pair);
        }
        var recipients=new TreeSet<Long>();
        for (var x:affected) {
            recipients.addAll(audience(x));
            var leaves=db.queryForList("""
                    select l.request_id from leave_record l join selection s on s.student_id=l.student_id and s.status=1
                    where s.course_id=? and ? between l.start_date and l.end_date and l.status='APPROVED' order by l.id
                    """,Long.class,x.courseId(),x.date());
            if (!leaves.isEmpty()) review.add(x.label()+" · 有效请假 "+leaves+"，请核对考勤");
            var records=db.queryForList("""
                    select id from attendance where course_id=? and attend_date=? and (section=? or section is null or section='') order by id
                    """,Long.class,x.courseId(),x.date(),x.section());
            if (!records.isEmpty()) review.add(x.label()+" · 保留既有考勤 "+records+"，需人工核对");
        }
        return new Plan(t,before,after,conflicts,review,List.copyOf(recipients),days);
    }

    @Transactional(isolation=Isolation.SERIALIZABLE)
    public Receipt publish(String user,String token,boolean confirmed) {
        check(confirmed,"请先人工核对课次与影响");
        var rows=db.queryForList("""
                select *,expires_at>now() valid from calendar_change where token=? and reviewer=? and semester=? for update
                """,token,user,semester.value());
        check(!rows.isEmpty(),"请使用本人预览");
        var row=rows.get(0);
        var receipt=new Receipt(((Number)row.get("id")).longValue(),((Number)row.get("version")).intValue()+1);
        if (row.get("published_at")!=null) return receipt;
        check("1".equals(row.get("valid").toString()),"预览已过期");
        db.queryForList("select campus from campus_term where semester=? order by campus for update",semester.value());
        Plan plan=calculate(read(row.get("draft"),Draft.class));
        check(plan.conflicts().isEmpty() && row.get("fingerprint").equals(db.queryForObject(
                "select sha2(?,256)",String.class,encode(plan))),"校历、名单或考勤已变化，请重新预览");
        for (var date:plan.days().keySet()) {
            db.update("insert into campus_day values(?,?,?,?) on duplicate key update version=values(version)",
                    semester.value(),plan.term().campus(),date,receipt.version());
            db.update("update teaching_day set version=version+1 where semester=? and actual_date=?",semester.value(),date);
        }
        for (var x:plan.before())
            db.update("update teaching_session set active=0 where course_id=? and actual_date=? and section=?",x.courseId(),x.date(),x.section());
        for (var x:plan.after()) {
            db.update("""
                    insert into teaching_session(course_id,actual_date,section,room,active) values(?,?,?,?,1)
                    on duplicate key update active=1,room=values(room)
                    """,x.courseId(),x.date(),x.section(),x.room());
            db.update("""
                    insert into session_origin values(?,?,?,?,?) on duplicate key update campus=values(campus),source_date=values(source_date)
                    """,x.courseId(),x.date(),x.section(),x.campus(),x.source());
        }
        db.update("update campus_term set version=version+1 where semester=? and campus=?",semester.value(),plan.term().campus());
        db.update("update calendar_change set published_at=now() where token=?",token);
        for (var uid:plan.recipients())
            db.update("insert into calendar_delivery(change_id,user_id) values(?,?)",receipt.id(),uid);
        return receipt;
    }

    private Set<Lesson> changes(List<Lesson> before,List<Lesson> after) {
        var affected=new LinkedHashSet<>(before);
        for (var x:after) if (!affected.remove(x)) affected.add(x);
        return affected;
    }

    private List<Long> audience(Lesson x) {
        return db.queryForList("""
                select u.id from sys_user u join student a on a.student_no=u.username
                join selection s on s.student_id=a.id where u.role='STUDENT' and u.status=1 and s.status=1 and s.course_id=?
                union select u.id from sys_user u join teacher a on a.teacher_no=u.username
                join course c on c.teacher_id=a.id where u.role='TEACHER' and u.status=1 and c.id=?
                """,Long.class,x.courseId(),x.courseId());
    }

    // 仅消费已提交的版本。取消过时任务，旧名单在执行前与当前授课和选课关系取交集。
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=3000)
    @Transactional
    public void deliver() {
        var rows=db.queryForList("""
                select change_id,user_id from calendar_delivery where state='PENDING'
                order by change_id,user_id limit 50 for update skip locked
                """);
        Map<Long,Set<Long>> allowed=new HashMap<>();
        for (var row:rows) {
            long id=((Number)row.get("change_id")).longValue(),uid=((Number)row.get("user_id")).longValue();
            var recipients=allowed.computeIfAbsent(id,key -> {
                var users=new HashSet<Long>();
                var snapshots=db.queryForList("""
                        select c.snapshot from calendar_change c join campus_term t
                        on c.semester=t.semester and c.campus=t.campus
                        where c.id=? and c.semester=? and c.published_at is not null and c.version+1=t.version for share
                        """,String.class,key,semester.value());
                if (!snapshots.isEmpty()) {
                    var plan=read(snapshots.get(0),Plan.class);
                    for (var lesson:changes(plan.before(),plan.after())) users.addAll(audience(lesson));
                }
                return users;
            });
            boolean send=recipients.contains(uid);
            if (send) notifications.create(uid,"CALENDAR","教学安排已调整",
                    "请查看实际课表，核对上课日期、教室及相关请假与考勤。","CALENDAR",id);
            db.update("update calendar_delivery set state=?,processed_at=now() where change_id=? and user_id=?",
                    send?"SENT":"CANCELLED",id,uid);
        }
    }
}
