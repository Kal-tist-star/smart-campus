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
 * 本地 Ollama 服务商实现(默认 qwen3:8b):
 * POST {base}/api/chat;流式输出 NDJSON;工具消息为简化格式(无 id/type)。
 */
@Slf4j
@Service
public class OllamaLmClient extends AbstractLmClient {

    @Value("${ollama.base-url}")
    private String baseUrl;

    @Value("${ollama.model}")
    private String model;

    @Override
    public String name() {
        return "ollama";
    }

    @Override
    protected String modelName() {
        return model;
    }

    @Override
    protected String chatUrl() {
        return baseUrl + "/api/chat";
    }

    @Override
    protected String authToken() {
        return null;
    }

    @Override
    public String chat(List<ChatMessage> messages) {
        return chatWithTools(messages, List.of()).getContent();
    }

    @Override
    protected void customizeChatBody(Map<String, Object> body) {
        // 此系列模板以 <think> 开头。普通问答和工具回填都只读取 Ollama 的最终 content。
        // 模型名可能带 registry 前缀(registry.ollama.ai/library/qwen3:4b)，用包含匹配而非严格匹配
        boolean thinkingModel = model != null
                && model.toLowerCase(java.util.Locale.ROOT).contains("qwen3");
        // 本机 8G 显存下 qwen3:4b 若关闭思维链会退化为"复述任务"，反而让审批文案不可用；
        // 这里保留思维链，同时把 num_predict 放宽到 4096，确保思维链之后仍有正文输出。
        body.put("think", thinkingModel);
        Map<String, Object> options = new LinkedHashMap<>();
        // 512 会把制度类长答案截断；思考模型需要为思维链预留额度
        options.put("num_predict", thinkingModel ? 4096 : 1024);
        options.put("temperature", 0.7);
        body.put("options", options);
    }

    /**
     * Ollama 工具消息差异:
     * - tool 消息无 tool_call_id;
     * - assistant 的 tool_calls 无 id/type;
     * - arguments 须为 JSON 对象(Ollama 与 OpenAI 协议不同,后者为字符串);
     * - content 为空时省略。
     */
    @Override
    protected Map<String, Object> serializeMessage(ChatMessage m) {
        if ("tool".equals(m.getRole())) {
            Map<String, Object> msg = new LinkedHashMap<>();
            msg.put("role", "tool");
            msg.put("content", m.getContent() == null ? "" : m.getContent());
            return msg;
        }
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("role", m.getRole());
        if (m.getContent() != null && !m.getContent().isBlank()) {
            msg.put("content", m.getContent());
        }
        if (m.getToolCalls() != null && !m.getToolCalls().isEmpty()) {
            List<Map<String, Object>> calls = new ArrayList<>();
            for (AiToolCall tc : m.getToolCalls()) {
                Map<String, Object> fn = new LinkedHashMap<>();
                fn.put("name", tc.getName());
                fn.put("arguments", parseArgs(tc.getArguments()));
                Map<String, Object> call = new LinkedHashMap<>();
                call.put("function", fn);
                calls.add(call);
            }
            msg.put("tool_calls", calls);
        }
        return msg;
    }

    /** arguments JSON 字符串转对象;解析失败兜底为空对象 */
    private Object parseArgs(String arguments) {
        if (arguments == null || arguments.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readTree(arguments);
        } catch (Exception e) {
            log.warn("工具参数解析失败,按空对象处理: {}", e.getMessage());
            return Map.of();
        }
    }

    @Override
    protected String extractContent(JsonNode root) {
        checkError(root);
        return root.path("message").path("content").asText("");
    }

    @Override
    protected List<AiToolCall> parseToolCalls(JsonNode root) {
        checkError(root);
        List<AiToolCall> calls = new ArrayList<>();
        JsonNode arr = root.path("message").path("tool_calls");
        for (JsonNode tc : arr) {
            AiToolCall call = new AiToolCall();
            call.setName(tc.path("function").path("name").asText(""));
            // Ollama 返回的 arguments 是 JSON 对象(非字符串),统一转成 JSON 文本
            JsonNode args = tc.path("function").path("arguments");
            if (args.isMissingNode() || args.isNull()) {
                call.setArguments("{}");
            } else {
                call.setArguments(args.isTextual() ? args.asText() : args.toString());
            }
            calls.add(call);
        }
        return calls;
    }

    @Override
    protected Usage extractUsage(JsonNode root) {
        checkError(root);
        return new Usage(root.path("prompt_eval_count").asInt(0),
                root.path("eval_count").asInt(0));
    }

    @Override
    public String modelLabel() {
        return model;
    }

    private void checkError(JsonNode root) {
        JsonNode err = root.path("error");
        if (!err.isMissingNode() && !err.asText().isBlank()) {
            throw new RuntimeException("Ollama 返回错误: " + err.asText());
        }
    }

    @Override
    public void chatStream(List<ChatMessage> messages, Consumer<String> onDelta, Runnable onDone,
                           Consumer<Usage> onUsage) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("stream", true);
        List<Map<String, Object>> payload = new ArrayList<>();
        for (ChatMessage m : messages) {
            payload.add(serializeMessage(m));
        }
        body.put("messages", payload);
        customizeChatBody(body);
        postLines(baseUrl + "/api/chat", body, null, line -> {
            JsonNode node = parse(line);
            JsonNode err = node.path("error");
            if (!err.isMissingNode() && !err.asText().isBlank()) {
                throw new RuntimeException("Ollama 返回错误: " + err.asText());
            }
            String delta = node.path("message").path("content").asText("");
            if (!delta.isEmpty()) {
                onDelta.accept(delta);
            }
            // 末行(done=true)携带 token 统计
            if (node.path("done").asBoolean(false)) {
                onUsage.accept(new Usage(node.path("prompt_eval_count").asInt(0),
                        node.path("eval_count").asInt(0)));
            }
        });
        onDone.run();
    }
}
