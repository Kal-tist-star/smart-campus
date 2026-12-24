package com.smartcampus.dto;

import lombok.Data;

/** 审批通过/拒绝时的意见 */
@Data
public class ApprovalDecisionRequest {

    private String comment;
}
