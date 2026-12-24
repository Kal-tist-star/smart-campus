package com.smartcampus.service.approval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcampus.entity.ApprovalRequest;
import com.smartcampus.entity.LeaveRecord;
import com.smartcampus.mapper.LeaveRecordMapper;
import com.smartcampus.service.LeaveImpactService;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 请假审批通过后执行：生成请假记录 */
@Component
public class LeaveHandler implements ApprovalHandler {

    private final LeaveRecordMapper leaveRecordMapper;
    private final LeaveImpactService impact;
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules().disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public LeaveHandler(LeaveRecordMapper leaveRecordMapper, LeaveImpactService impact) {
        this.leaveRecordMapper = leaveRecordMapper;
        this.impact = impact;
    }

    @Override
    public String type() {
        return "LEAVE";
    }

    @Override
    public void execute(ApprovalRequest request) {
        try {
            JsonNode p = objectMapper.readTree(request.getPayloadJson());
            LocalDate start = LocalDate.parse(p.path("startDate").asText());
            LocalDate end = LocalDate.parse(p.path("endDate").asText());
            int days = p.path("days").asInt((int) (end.toEpochDay() - start.toEpochDay()) + 1);
            LeaveRecord r = new LeaveRecord();
            r.setRequestId(request.getId());
            r.setStudentId(request.getStudentId());
            r.setStartDate(start);
            r.setEndDate(end);
            r.setDays(days);
            r.setReason(request.getReason());
            r.setStatus("APPROVED");
            r.setCreateTime(LocalDateTime.now());
            leaveRecordMapper.insert(r);

            var lessons = objectMapper.treeToValue(p.required("lessons"), LeaveImpactService.Lesson[].class);
            var review = new java.util.ArrayList<String>();
            impact.recordAttendance(request, java.util.List.of(lessons), review);
            var receipt = (com.fasterxml.jackson.databind.node.ObjectNode) p;
            receipt.put("marked", lessons.length - review.size());
            receipt.set("review", objectMapper.valueToTree(review));
            request.setPayloadJson(objectMapper.writeValueAsString(receipt));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalArgumentException("请假数据不完整，请重新核对", e);
        }
    }
}
