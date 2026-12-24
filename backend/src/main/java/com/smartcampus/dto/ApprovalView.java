package com.smartcampus.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 审批申请单视图：学生端/审批中心共用 */
@Data
public class ApprovalView {

    private Long id;

    private String requestNo;

    private String type;

    private String typeLabel;

    private String studentName;

    private String studentNo;

    private String title;

    private String reason;

    private Map<String, Object> payload;

    private String status;

    private String statusLabel;

    private Integer currentStep;

    private String currentApproverName;

    private List<StepView> steps;

    private LocalDateTime submittedAt;

    private LocalDateTime decidedAt;

    private String decisionComment;

    private boolean canApprove;

    private boolean canCancel;

    @Data
    public static class StepView {

        private Integer stepNo;

        private String approverType;

        private String roleLabel;

        private Long approverId;

        private String approverName;

        private String status;

        private String comment;

        private LocalDateTime decidedAt;
    }
}
