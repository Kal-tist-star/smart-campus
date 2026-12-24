package com.smartcampus.service;

import com.smartcampus.config.CurrentSemester;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CampusEvents {
    private final JdbcTemplate db;
    private final CurrentSemester term;
    private final NotificationService notifications;
    private static final Set<String> PATHS=Set.of("/notices","/courses","/exams","/schedule");
    public record Draft(String eventId,int revision,long noticeId,String sourceHash,int paragraph,String title,
                        String grade,Long majorId,LocalDateTime deadline,String place,String materials,
                        String entryPath,boolean confirmed,boolean withdraw) {}
    static final String SOURCE="""
            select id,title,content,sha2(json_array(title,content,target_type),256) sourceHash
            from notice where id=? and target_type in ('ALL','STUDENT','')
            """;
    Map<String,Object> source(long id,boolean lock) {
        var rows=db.queryForList(SOURCE+(lock?" for update":""),id);
        if (rows.isEmpty()) throw new IllegalArgumentException("请选择学生可见的公告");
        return rows.get(0);
    }

    public List<Map<String,Object>> versions(long noticeId) {
        return db.queryForList("""
                select event_id eventId,revision,paragraph,title,grade,major_id majorId,deadline,place,materials,
                entry_path entryPath,withdrawn,reviewer,reviewed_at reviewedAt,original
                from campus_event where notice_id=? and semester=? order by reviewed_at desc,revision desc
                """,noticeId,term.value());
    }

    @Transactional
    public String publish(String reviewer,Draft d) {
        if (!d.confirmed()) throw new IllegalArgumentException("请人工核对公告原文、适用范围与截止时间");
        var source=source(d.noticeId(),true);
        if (!Objects.equals(source.get("sourceHash"),d.sourceHash())) throw new IllegalArgumentException("原公告已变化，请重新提取");
        String id=d.eventId()==null ? UUID.randomUUID().toString() : d.eventId();
        int rev=d.revision()+1;
        if (d.eventId()==null && d.revision()==0 && !d.withdraw()) {
            var existing=db.queryForList("select event_id from campus_event where notice_id=? and semester=? and revision=1 and paragraph=? and title=? and source_hash=? and deadline=? for update",
                    String.class,d.noticeId(),term.value(),d.paragraph(),d.title(),d.sourceHash(),d.deadline());
            if (!existing.isEmpty()) throw new IllegalArgumentException("该原文事项已经发布，请从版本记录中更正");
        }
        if (d.eventId()!=null) {
            var old=db.queryForList("""
                    select revision from campus_event where event_id=? and notice_id=? and semester=?
                    order by revision desc limit 1 for update
                    """,Integer.class,id,d.noticeId(),term.value());
            if (old.isEmpty() || old.get(0)!=d.revision() || Boolean.TRUE.equals(db.queryForObject(
                    "select withdrawn from campus_event where event_id=? and revision=?",Boolean.class,id,d.revision()))) throw new IllegalArgumentException("版本已变化，请刷新");
            db.update("update event_reminder set state='CANCELLED' where event_id=? and state='PENDING'",id);
        } else if (rev!=1 || d.withdraw()) throw new IllegalArgumentException("无效的事件版本");
        if (d.withdraw()) {
            db.update("""
                    insert into campus_event(event_id,revision,notice_id,source_hash,original,paragraph,semester,title,grade,
                    major_id,deadline,place,materials,entry_path,reviewer,withdrawn)
                    select event_id,?,notice_id,source_hash,original,paragraph,semester,title,grade,major_id,deadline,place,
                    materials,entry_path,?,1 from campus_event where event_id=? and revision=?
                    """,rev,reviewer,id,d.revision());
            return id;
        }
        String original=source.get("content").toString();
        String[] lines=original.split("\\R");
        if (d.paragraph()<1 || d.paragraph()>lines.length || lines[d.paragraph()-1].isBlank()
                || d.title()==null || d.title().isBlank() || d.title().length()>100
                || d.grade()==null || !d.grade().matches("ALL|20[0-9]{2}")
                || d.deadline()==null || !d.deadline().isAfter(LocalDateTime.now(ExamService.SCHOOL))
                || d.entryPath()==null || !PATHS.contains(d.entryPath())
                || d.majorId()!=null && db.queryForList("select id from major where id=?",d.majorId()).isEmpty())
            throw new IllegalArgumentException("请核对原文行号、标题、年级、专业、未来截止时刻和校内入口");
        db.update("""
                insert into campus_event(event_id,revision,notice_id,source_hash,original,paragraph,semester,title,grade,
                major_id,deadline,place,materials,entry_path,reviewer) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,id,rev,d.noticeId(),d.sourceHash(),original,d.paragraph(),term.value(),d.title(),d.grade(),d.majorId(),
                d.deadline(),d.place(),d.materials(),d.entryPath(),reviewer);
        db.update("""
                insert into event_recipient(user_id,event_id,revision,subscribed)
                select e.user_id,e.event_id,e.revision,coalesce((select r.subscribed from event_recipient r
                where r.event_id=e.event_id and r.user_id=e.user_id order by revision desc limit 1),1)
                from eligible_event e where e.event_id=? and e.revision=?
                """,id,rev);
        db.update("""
                insert into event_reminder(user_id,event_id,revision,kind,due_at)
                select user_id,event_id,revision,if(revision=1,'NEW','UPDATE'),now() from event_recipient
                where event_id=? and revision=? and subscribed=1
                """,id,rev);
        db.update("""
                insert into event_reminder(user_id,event_id,revision,kind,due_at,state)
                select user_id,event_id,revision,'DUE',date_sub(?,interval 1 day),if(subscribed,'PENDING','CANCELLED')
                from event_recipient where event_id=? and revision=? and ?>date_add(now(),interval 1 day)
                """,d.deadline(),id,rev,d.deadline());
        return id;
    }

    public List<Map<String,Object>> mine(String user) {
        var rows=db.queryForList("""
                select r.event_id eventId,r.revision,r.subscribed,r.handled,
                case when last.withdrawn then '已撤销' when e.user_id is null then '适用范围或原文已变更'
                when e.deadline<=now() then '已截止' when r.handled then '已处理'
                when r.revision>1 then '已更正' else '待处理' end status,
                e.title,e.grade,e.major_name majorName,e.deadline,e.place,e.materials,e.paragraph,
                e.notice_title noticeTitle,e.notice_id noticeId,e.original,
                if(e.deadline>now(),e.entry_path,null) entryPath,if(e.user_id is not null,p.deadline,null) previousDeadline
                from event_recipient r join sys_user u on u.id=r.user_id and u.username=? and u.status=1 and u.role='STUDENT'
                join campus_event last on last.event_id=r.event_id and last.semester=?
                and last.revision=(select max(v.revision) from campus_event v where v.event_id=r.event_id)
                left join eligible_event e on e.user_id=r.user_id and e.event_id=r.event_id and e.revision=r.revision
                left join event_recipient old on old.user_id=r.user_id and old.event_id=r.event_id and old.revision=r.revision-1
                left join campus_event p on p.event_id=old.event_id and p.revision=old.revision
                where r.revision=(select max(a.revision) from event_recipient a where a.event_id=r.event_id and a.user_id=r.user_id)
                order by e.deadline is null,e.deadline<=now(),e.deadline,r.event_id
                """,user,term.value());
        for (var row:rows) {
            var text=row.remove("original");
            if (text!=null) row.put("quote",text.toString().split("\\R")[((Number)row.get("paragraph")).intValue()-1]);
        }
        return rows;
    }

    @Transactional
    public void preference(String user,String id,int revision,String action) {
        var people=db.queryForList("""
                select user_id from eligible_event where username=? and event_id=? and revision=? and semester=?
                and deadline>now() for update
                """,Long.class,user,id,revision,term.value());
        if (people.isEmpty()) throw new IllegalArgumentException("待办已变化，请刷新");
        long uid=people.get(0);
        String set=switch(action) {
            case "subscribe" -> "subscribed=1";
            case "mute" -> "subscribed=0";
            case "done" -> "handled=1";
            case "undo" -> "handled=0";
            default -> throw new IllegalArgumentException("无效操作");
        };
        db.update("update event_recipient set "+set+" where user_id=? and event_id=? and revision=?",uid,id,revision);
        db.update("""
                update event_reminder t join event_recipient r using(user_id,event_id,revision)
                set t.state=if(r.subscribed and not r.handled and t.kind='DUE','PENDING','CANCELLED')
                where t.user_id=? and t.event_id=? and t.revision=? and t.state<>'SENT'
                """,uid,id,revision);
    }

    // 一次事务只消费一小批，失败时任务仍在。站内信不持有公告原文或历史链接。
    @Scheduled(fixedDelay=5000)
    @Transactional
    public void deliver() {
        var jobs=db.queryForList("""
                select * from event_reminder where state='PENDING' and due_at<=now()
                order by due_at limit 50 for update skip locked
                """);
        for (var job:jobs) {
            var uid=((Number)job.get("user_id")).longValue();
            Object id=job.get("event_id"), rev=job.get("revision"), kind=job.get("kind");
            boolean send=!db.queryForList("""
                    select r.user_id from event_recipient r join eligible_event e using(user_id,event_id,revision)
                    where r.user_id=? and r.event_id=? and r.revision=? and r.subscribed and not r.handled
                    and e.semester=? and e.deadline>now() for share
                    """,uid,id,rev,term.value()).isEmpty();
            if (send) notifications.create(uid,"CAMPUS",switch(kind.toString()) {
                case "UPDATE" -> "校园待办已更正";
                case "DUE" -> "校园待办将在一天内截止";
                default -> "你有新的校园待办";
            },"请在首页核对当前适用条件、截止时间与办理入口。","EVENT",null);
            db.update("""
                    update event_reminder set state=?,sent_at=if(?,now(),null)
                    where user_id=? and event_id=? and revision=? and kind=?
                    """,send?"SENT":"CANCELLED",send,uid,id,rev,kind);
        }
    }
}
