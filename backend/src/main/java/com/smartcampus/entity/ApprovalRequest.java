package com.smartcampus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 审批申请单：退课/补选/请假共用 */
@Data
@TableName("approval_request")
public class ApprovalRequest {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String requestNo;

    /** COURSE_DROP / COURSE_ADD / LEAVE */
    private String type;

    private Long studentId;

    private String title;

    private String reason;

    /** 类型相关参数 JSON：courseId/courseName/startDate/endDate/days... */
    private String payloadJson;

    /** PENDING / APPROVED / REJECTED / CANCELLED / EXPIRED / FAILED */
    private String status;

    private Integer currentStep;

    /** 当前审批人 sys_user.id */
    private Long currentApproverId;

    private LocalDateTime submittedAt;

    private LocalDateTime decidedAt;

    private String decisionComment;

    private LocalDateTime expiresAt;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
