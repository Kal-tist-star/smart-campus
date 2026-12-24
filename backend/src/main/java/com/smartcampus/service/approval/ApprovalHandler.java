package com.smartcampus.service.approval;

import com.smartcampus.entity.ApprovalRequest;

/** 审批通过后的业务执行器；每种申请类型一个实现 */
public interface ApprovalHandler {

    String type();

    void execute(ApprovalRequest request);
}
