package com.smartcampus.dto;

import lombok.Data;

import java.time.LocalDate;

/** 学生提交审批申请（前端从 ApprovalDraft.payload 透传） */
@Data
public class ApprovalSubmitRequest {

    /** COURSE_DROP / COURSE_ADD / LEAVE */
    private String type;

    private Long courseId;

    private String courseName;

    private LocalDate startDate;

    private LocalDate endDate;

    private String reason;
    private Long examId;
    private boolean materialConfirmed;
    private String previewId;
    private String idempotencyKey;
}
