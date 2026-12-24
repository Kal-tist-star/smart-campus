package com.smartcampus.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.dto.ApprovalDraft;
import com.smartcampus.dto.ApprovalSubmitRequest;
import com.smartcampus.entity.ApprovalRequest;
import com.smartcampus.service.ApprovalRoutingService.ResolvedDraft;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ApprovalConfirmation {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final LeaveImpactService impact;
    private static final String CHANGED="审批链、名额、课次、考试、材料或规则已变化，请刷新预览并重新确认";

    private String hash(Object value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(value)));
        } catch (Exception ex) { throw new IllegalStateException("无法核对申请内容",ex); }
    }

    ApprovalDraft preview(String user, long student, ApprovalSubmitRequest req) {
        var resolved=impact.resolve(user,student,req,false);
        ApprovalDraft draft=resolved.draft();
        String id=UUID.randomUUID().toString();
        var expires=LocalDateTime.now(ExamService.SCHOOL).plusMinutes(10).withNano(0);
        db.update("insert into approval_preview(id,student_id,action,fingerprint,expires_at) values(?,?,?,?,?)",
                id,student,req.getType(),hash(resolved),expires);
        draft.setPreviewId(id);
        draft.setExpiresAt(expires.toString());
        draft.setRisk(switch (req.getType()) {
            case "LEAVE" -> "L2 · 终审将更新对应考勤";
            case "DEFER" -> "L2 · 需核实材料并独立审批";
            case "COURSE_DROP" -> "L1 · 退课后原名额无法保证恢复";
            default -> "L1 · 补选需审批";
        });
        return draft;
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=3600000)
    public void purgeExpired() {
        db.update("delete from approval_preview where request_id is null and expires_at<?",LocalDateTime.now(ExamService.SCHOOL));
    }

    boolean failed(long requestId) {
        return db.queryForObject("""
                select exists(select 1 from ai_chat_log where model='approval-executor' and json_valid(answer)
                  and json_extract(answer,'$.requestId')=? and json_extract(answer,'$.outcome')='FAILED')
                """,Boolean.class,requestId);
    }

    void lockRequest(long id) {
        db.queryForList("select id from approval_request where id=? for update",id);
    }

    Long replay(long student, ApprovalSubmitRequest req) {
        if (req.getPreviewId()==null || req.getIdempotencyKey()==null || !req.getIdempotencyKey().matches("[a-zA-Z0-9_-]{8,80}"))
            throw new IllegalArgumentException("请先预览并确认本次申请");
        db.queryForObject("select id from student where id=? for update",Long.class,student);
        var prior=db.queryForList("select body_hash,request_id from approval_preview where student_id=? and retry_key=?",
                student,req.getIdempotencyKey());
        if (prior.isEmpty()) return null;
        if (!hash(req).equals(prior.get(0).get("body_hash"))) throw new IllegalArgumentException("幂等键已用于其他申请内容");
        return ((Number)prior.get(0).get("request_id")).longValue();
    }

    ResolvedDraft confirm(String user, long student, ApprovalSubmitRequest req) {
        if (req.getReason()==null || req.getReason().isBlank() || req.getReason().length()>200 || "（待填写）".equals(req.getReason()))
            throw new IllegalArgumentException("请填写 1 至 200 字申请原因");
        if ("DEFER".equals(req.getType()) && !req.isMaterialConfirmed()) throw new IllegalArgumentException("请确认已按指定渠道提供材料");
        var rows=db.queryForList("""
                select fingerprint from approval_preview where id=? and student_id=? and action=?
                 and expires_at>? and request_id is null for update
                """,String.class,req.getPreviewId(),student,req.getType(),LocalDateTime.now(ExamService.SCHOOL));
        if (rows.size()!=1) throw new ForbiddenException("预览已过期、已使用或不属于本次申请，请刷新");
        lockInputs(req,student);
        var current=impact.resolve(user,student,req,false);
        if (!hash(current).equals(rows.get(0))) throw new IllegalArgumentException(CHANGED);
        var p=current.draft().getPayload();
        p.put("previewId",req.getPreviewId());
        if ("DEFER".equals(req.getType())) p.put("materialConfirmed",true);
        return current;
    }

    void bind(ApprovalSubmitRequest req, Long id) {
        if (db.update("update approval_preview set retry_key=?,body_hash=?,request_id=? where id=? and request_id is null",
                req.getIdempotencyKey(),hash(req),id,req.getPreviewId())!=1) throw new IllegalStateException(CHANGED);
    }

    // 与审批共用事务，防止校历、当前名单或考场在核对后、写入前变化。
    private void lockInputs(ApprovalSubmitRequest req, long student) {
        if ("DEFER".equals(req.getType()) || "LEAVE".equals(req.getType())) {
            db.queryForList("select version from academic_policy where published=1 for share");
            db.queryForList("""
                    select e.id from exam_session e join exam_candidate x on x.exam_id=e.id
                    where x.student_id=? for update
                    """,student);
        }
        if ("LEAVE".equals(req.getType())) {
            db.queryForList("select id from selection where student_id=? for update",student);
            db.queryForList("select actual_date from teaching_day where actual_date between ? and ? for share",
                    req.getStartDate(),req.getEndDate());
            db.queryForList("""
                    select l.course_id from teaching_session l join selection s on s.course_id=l.course_id
                    where s.student_id=? and l.actual_date between ? and ? for share
                    """,student,req.getStartDate(),req.getEndDate());
        } else if (req.getCourseId()!=null && !"DEFER".equals(req.getType())) {
            db.queryForList("select id from course where id=? for update",req.getCourseId());
        }
    }

    void recheck(ApprovalRequest request) {
        var hashes=db.queryForList("select fingerprint from approval_preview where request_id=?",String.class,request.getId());
        if (hashes.isEmpty()) {
            if (Set.of("LEAVE","DEFER").contains(request.getType()))
                throw new IllegalArgumentException("历史申请缺少课次预览，请驳回后重新申请");
            return;
        }
        ApprovalSubmitRequest req;
        try { req=json.readValue(request.getPayloadJson(),ApprovalSubmitRequest.class); }
        catch(Exception ex) { throw new IllegalArgumentException("申请数据不完整，请重新办理"); }
        req.setType(request.getType());
        req.setReason(request.getReason());
        String no=db.queryForObject("select student_no from student where id=? for update",String.class,request.getStudentId());
        lockInputs(req,request.getStudentId());
        var resolved=impact.resolve(no,request.getStudentId(),req,true);
        if (!hash(resolved).equals(hashes.get(0))) throw new IllegalArgumentException(CHANGED);
    }
}
