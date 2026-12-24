package com.smartcampus.service.approval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcampus.entity.ApprovalRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class DeferHandler implements ApprovalHandler {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public String type() { return "DEFER"; }

    public void execute(ApprovalRequest request) {
        try {
            long exam=json.readTree(request.getPayloadJson()).path("examId").asLong();
            if (db.update("""
                    update exam_candidate set defer_request_id=? where student_id=? and exam_id=? and defer_request_id is null
                    """,request.getId(),request.getStudentId(),exam)!=1)
                throw new IllegalArgumentException("考生名单或缓考状态已变化，请重新核对");
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalArgumentException("缺少场次信息");
        }
    }
}
