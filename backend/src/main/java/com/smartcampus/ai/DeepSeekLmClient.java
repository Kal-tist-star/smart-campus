package com.smartcampus.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartcampus.dto.AiToolCall;
import com.smartcampus.dto.ChatMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 云端 DeepSeek 服务商实现(OpenAI 兼容协议):
 * POST {base}/chat/completions;流式输出 SSE 行(data: ...)。
 * API Key 从环境变量 DEEPSEEK_API_KEY 注入,不落盘、不进代码仓库。
 */
@Slf4j
@Service
public class DeepSeekLmClient extends AbstractLmClient {

    @Value("${deepseek.base-url}")
    private String baseUrl;

    @Value("${deepseek.api-key}")
    private String apiKey;

    @Value("${deepseek.model}")
    private String model;

    @Override
    public String name() {
        return "deepseek";
    }

    @Override
    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }

    @Override
    protected String modelName() {
        return model;
    }

    @Override
    protected String chatUrl() {
        return baseUrl + "/chat/completions";
    }

    @Override
    protected String authToken() {
        checkKey();
        return apiKey;
    }

    @Override
    public String chat(List<ChatMessage> messages) {
        return chatWithTools(messages, List.of()).getContent();
    }

    private void checkKey() {
        if (apiKey == null || apiKey.isBlank()) {
            throw new RuntimeException("未配置 DeepSeek API Key,请设置环境变量 DEEPSEEK_API_KEY 后重启");
        }
    }

    @Override
    protected String extractContent(JsonNode root) {
        return root.path("choices").path(0).path("message").path("content").asText("");
    }

    @Override
    protected List<AiToolCall> parseToolCalls(JsonNode root) {
        List<AiToolCall> calls = new ArrayList<>();
        JsonNode arr = root.path("choices").path(0).path("message").path("tool_calls");
        for (JsonNode tc : arr) {
            AiToolCall call = new AiToolCall();
            call.setId(tc.path("id").asText(""));
            call.setName(tc.path("function").path("name").asText(""));
            call.setArguments(tc.path("function").path("arguments").asText(""));
            calls.add(call);
        }
        return calls;
    }

    @Override
    protected Usage extractUsage(JsonNode root) {
        JsonNode u = root.path("usage");
        if (u.isMissingNode() || u.isNull()) {
            return new Usage();
        }
        return new Usage(u.path("prompt_tokens").asInt(0), u.path("completion_tokens").asInt(0));
    }

    @Override
    public String modelLabel() {
        return model;
    }

    @Override
    public void chatStream(List<ChatMessage> messages, Consumer<String> onDelta, Runnable onDone,
                           Consumer<Usage> onUsage) {
        checkKey();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("stream", true);
        body.put("messages", toStreamPayload(messages));
        // 要求流式响应末尾携带 usage 统计
        body.put("stream_options", Map.of("include_usage", true));
        postLines(baseUrl + "/chat/completions", body, apiKey, line -> {
            String data = line.startsWith("data:") ? line.substring(5).trim() : line;
            if (data.isEmpty() || "[DONE]".equals(data)) {
                return;
            }
            JsonNode root = parse(data);
            String delta = root.path("choices").path(0)
                    .path("delta").path("content").asText("");
            if (!delta.isEmpty()) {
                onDelta.accept(delta);
            }
            JsonNode usage = root.path("usage");
            if (!usage.isMissingNode() && usage.has("prompt_tokens")) {
                onUsage.accept(new Usage(usage.path("prompt_tokens").asInt(0),
                        usage.path("completion_tokens").asInt(0)));
            }
        });
        onDone.run();
    }

    private List<Map<String, Object>> toStreamPayload(List<ChatMessage> messages) {
        List<Map<String, Object>> payload = new ArrayList<>();
        for (ChatMessage m : messages) {
            payload.add(serializeMessage(m));
        }
        return payload;
    }
}
