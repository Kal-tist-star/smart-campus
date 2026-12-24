package com.smartcampus.service.approval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcampus.entity.ApprovalRequest;
import com.smartcampus.service.SelectionService;
import org.springframework.stereotype.Component;

/** 退课审批通过后执行：复用既有退课事务 */
@Component
public class CourseDropHandler implements ApprovalHandler {

    private final SelectionService selectionService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public CourseDropHandler(SelectionService selectionService) {
        this.selectionService = selectionService;
    }

    @Override
    public String type() {
        return "COURSE_DROP";
    }

    @Override
    public void execute(ApprovalRequest request) {
        try {
            JsonNode p = objectMapper.readTree(request.getPayloadJson());
            long courseId = p.path("courseId").asLong();
            if (courseId == 0) {
                throw new RuntimeException("申请缺少课程信息");
            }
            selectionService.dropCourse(request.getStudentId(), courseId);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("退课执行失败：" + e.getMessage(), e);
        }
    }
}
