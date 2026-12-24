package com.smartcampus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 审批步骤：WAITING/PENDING/APPROVED/REJECTED/SKIPPED */
@Data
@TableName("approval_step")
public class ApprovalStep {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long requestId;

    private Integer stepNo;

    /** COURSE_TEACHER / CLASS_COUNSELOR / ADMIN */
    private String approverType;

    /** 解析后的审批人 sys_user.id */
    private Long approverId;

    private String status;

    private String comment;

    private LocalDateTime decidedAt;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
