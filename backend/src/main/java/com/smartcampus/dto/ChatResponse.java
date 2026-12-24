package com.smartcampus.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * AI 问答响应:回答正文 + 检索增强命中来源
 */
@Data
public class ChatResponse {

    private String answer;

    private List<KbSource> sources;

    /** 兼容旧字段：v2 的写操作改为 approval_draft 卡片，本字段不再使用 */
    private PendingAction pendingAction;

    /** 会话ID：首轮自动创建后返回，前端后续带上 */
    private Long conversationId;

    /** 结构化卡片：approval_draft / request_status / page_preview */
    private List<Map<String, Object>> cards = List.of();

    /** 意图路由结果：rag / function / chat，统一入口使用 */
    private String intent;

    /** 本次问答日志ID：前端满意度评价(👍/👎)回传 */
    private Long logId;

    public ChatResponse() {
    }

    public ChatResponse(String answer, List<KbSource> sources) {
        this.answer = answer;
        this.sources = sources;
    }

    /** 带待确认动作的构造：用于 Function Calling 产出写操作待确认信息 */
    public ChatResponse(String answer, List<KbSource> sources, PendingAction pendingAction) {
        this.answer = answer;
        this.sources = sources;
        this.pendingAction = pendingAction;
    }

    public ChatResponse(String answer, List<KbSource> sources, Long conversationId,
                        List<Map<String, Object>> cards) {
        this.answer = answer;
        this.sources = sources;
        this.conversationId = conversationId;
        this.cards = cards == null ? List.of() : cards;
    }
}
