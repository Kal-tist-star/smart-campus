package com.smartcampus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 审批规则链：同一 type+condition_code 的多行构成一条链。
 * 条件在 ApprovalRoutingService 里判定，本表只存“链”。
 */
@Data
@TableName("approval_rule")
public class ApprovalRule {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String type;

    private String conditionCode;

    private Integer priority;

    private Integer stepNo;

    private String approverType;

    private Integer enabled;
}
