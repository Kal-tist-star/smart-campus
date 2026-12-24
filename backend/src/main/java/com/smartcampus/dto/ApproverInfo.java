package com.smartcampus.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 申请预览卡上的审批人展示信息 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ApproverInfo {

    private String role;

    private String name;
}
