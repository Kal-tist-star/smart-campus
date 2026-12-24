package com.smartcampus.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 申请事务仅登记投递任务。读取已提交的任务，站内信和任务移除在同一事务完成。 */
@Service
@RequiredArgsConstructor
public class ApprovalOutbox {
    private final JdbcTemplate db;
    private final NotificationService notifications;

    void enqueue(long userId, String kind, String title, String text, long requestId) {
        db.update("insert into approval_outbox(user_id,kind,title,content,request_id) values(?,?,?,?,?)",
                userId,kind,title,text,requestId);
    }

    @Scheduled(fixedDelay=3000)
    @Transactional
    public void deliver() {
        var jobs=db.queryForList("select * from approval_outbox order by id limit 50 for update skip locked");
        for (var job:jobs) {
            notifications.create((Long)job.get("user_id"),(String)job.get("kind"),(String)job.get("title"),
                    (String)job.get("content"),"APPROVAL",(Long)job.get("request_id"));
            db.update("delete from approval_outbox where id=?",job.get("id"));
        }
    }
}
