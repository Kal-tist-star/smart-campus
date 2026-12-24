package com.smartcampus.dto;

import lombok.Data;

import java.util.List;

/**
 * 大模型对话消息(OpenAI 兼容格式:system/user/assistant/tool)
 * 工具调用场景:assistant 消息携带 toolCalls,tool 消息携带 toolCallId(回填调用)与执行结果
 */
@Data
public class ChatMessage {

    private String role;

    private String content;

    /** assistant 发起的工具调用列表 */
    private List<AiToolCall> toolCalls;

    /** tool 结果消息对应的调用 id(DeepSeek 需要回填;Ollama 忽略) */
    private String toolCallId;

    public ChatMessage() {
    }

    public ChatMessage(String role, String content) {
        this.role = role;
        this.content = content;
    }
}
