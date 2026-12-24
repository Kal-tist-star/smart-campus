package com.smartcampus.ai;

import com.smartcampus.dto.AiToolCall;
import lombok.Data;

import java.util.List;

/**
 * 大模型一轮对话结果:文本内容 或 工具调用(二者至少其一非空),附用量统计
 */
@Data
public class ChatResult {

    private String content;

    private List<AiToolCall> toolCalls;

    private Usage usage;

    public ChatResult() {
    }

    public ChatResult(String content, List<AiToolCall> toolCalls) {
        this.content = content;
        this.toolCalls = toolCalls;
    }

    public boolean hasToolCalls() {
        return toolCalls != null && !toolCalls.isEmpty();
    }
}
