package com.smartcampus.service.approval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcampus.entity.ApprovalRequest;
import com.smartcampus.service.SelectionService;
import org.springframework.stereotype.Component;

/** 补选审批通过后执行：仍然校验冲突/重复/学分上限，容量已满时允许越权选入 */
@Component
public class CourseAddHandler implements ApprovalHandler {

    private final SelectionService selectionService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public CourseAddHandler(SelectionService selectionService) {
        this.selectionService = selectionService;
    }

    @Override
    public String type() {
        return "COURSE_ADD";
    }

    @Override
    public void execute(ApprovalRequest request) {
        try {
            JsonNode p = objectMapper.readTree(request.getPayloadJson());
            long courseId = p.path("courseId").asLong();
            if (courseId == 0) {
                throw new RuntimeException("申请缺少课程信息");
            }
            selectionService.selectCourseWithOverride(request.getStudentId(), courseId);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("补选执行失败：" + e.getMessage(), e);
        }
    }
}
