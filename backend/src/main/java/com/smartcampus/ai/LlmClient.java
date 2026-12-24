package com.smartcampus.ai;

import com.smartcampus.dto.ChatMessage;

import java.util.List;
import java.util.function.Consumer;

/**
 * 大模型服务商统一接口,屏蔽本地 Ollama 与云端 DeepSeek 的协议差异。
 * 支持普通对话、流式输出与工具调用(Function Calling),并回传用量统计。
 */
public interface LlmClient {

    /** 服务商标识:ollama / deepseek(与配置 ai.provider 对应) */
    String name();

    /** 当前使用的模型名(如 qwen3:8b / deepseek-chat) */
    String modelLabel();

    /**
     * 该服务商当前是否可用(云端需要 API Key)。
     * 默认可用;DeepSeek 在 Key 缺失时返回 false,上层据此自动退化为本地模型(离线兜底)。
     */
    default boolean isConfigured() {
        return true;
    }

    /** 非流式对话,返回完整回答 */
    String chat(List<ChatMessage> messages);

    /** 带工具定义的非流式对话;模型可能直接回答,也可能发起工具调用 */
    ChatResult chatWithTools(List<ChatMessage> messages, List<ToolDef> tools);

    /** 流式对话(用法用量回传版本) */
    void chatStream(List<ChatMessage> messages, Consumer<String> onDelta, Runnable onDone,
                    Consumer<Usage> onUsage);

    /**
     * 流式对话:每收到一段增量文本回调 onDelta,正常结束后回调 onDone;
     * 出错抛 RuntimeException(由调用方处理)。
     */
    default void chatStream(List<ChatMessage> messages, Consumer<String> onDelta, Runnable onDone) {
        chatStream(messages, onDelta, onDone, usage -> {
        });
    }
}
