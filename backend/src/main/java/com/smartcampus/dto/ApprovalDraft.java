package com.smartcampus.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 助手生成的申请预览（不写库）。
 * 前端渲染为“申请预览卡”，用户点“提交申请”后才调用 POST /api/approvals。
 */
@Data
public class ApprovalDraft {

    /** 固定为 approval_draft，供前端区分卡片类型 */
    private String cardType = "approval_draft";

    /** COURSE_DROP / COURSE_ADD / LEAVE */
    private String type;
    private String previewId;
    private String expiresAt;
    private String risk;

    private String title;

    private String reason;

    private String impact;

    private String policy;

    private List<ApproverInfo> approvers = new ArrayList<>();

    private Map<String, Object> payload = new LinkedHashMap<>();
}
