package com.smartcampus.dto;

import lombok.Data;

/**
 * 模型发起的工具调用(参数为 JSON 字符串,由服务端解析后参数化执行,不拼接 SQL)
 */
@Data
public class AiToolCall {

    /** 调用 id(DeepSeek/OpenAI 协议用于 tool 消息回填;Ollama 无此字段) */
    private String id;

    private String name;

    /** 结构化参数 JSON,如 {"semester":"2026-2027-1"} */
    private String arguments;
}
