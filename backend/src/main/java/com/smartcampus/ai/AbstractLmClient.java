package com.smartcampus.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcampus.dto.AiToolCall;
import com.smartcampus.dto.ChatMessage;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * 大模型 HTTP 客户端公共骨架:
 * - JDK HttpClient 处理非流式/流式请求;
 * - chatWithTools 走模板方法,消息序列化与响应解析由子类按协议覆写;
 * - 工具消息默认按 OpenAI 兼容格式(DeepSeek);Ollama 覆写为简化格式。
 */
public abstract class AbstractLmClient implements LlmClient {

    protected final ObjectMapper objectMapper = new ObjectMapper();
    protected final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20)).build();

    // ---------- 协议差异点(子类覆写) ----------

    /** 从响应中提取纯文本回答 */
    protected abstract String extractContent(JsonNode root);

    /** 从响应中解析模型发起的工具调用;无则返回空列表 */
    protected abstract List<AiToolCall> parseToolCalls(JsonNode root);

    /** 从响应中提取用量统计(token 数),服务商不支持时返回空统计 */
    protected Usage extractUsage(JsonNode root) {
        return new Usage();
    }

    /** 单条消息按服务商协议序列化(默认 OpenAI 兼容) */
    protected Map<String, Object> serializeMessage(ChatMessage m) {
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("role", m.getRole());
        if (m.getContent() != null && !m.getContent().isBlank()) {
            msg.put("content", m.getContent());
        } else if (m.getToolCalls() == null || m.getToolCalls().isEmpty()) {
            msg.put("content", "");
        }
        if ("tool".equals(m.getRole())) {
            msg.put("tool_call_id", m.getToolCallId());
        }
        if (m.getToolCalls() != null && !m.getToolCalls().isEmpty()) {
            List<Map<String, Object>> calls = new ArrayList<>();
            for (AiToolCall tc : m.getToolCalls()) {
                Map<String, Object> fn = new LinkedHashMap<>();
                fn.put("name", tc.getName());
                fn.put("arguments", tc.getArguments() == null ? "{}" : tc.getArguments());
                Map<String, Object> call = new LinkedHashMap<>();
                call.put("id", tc.getId() == null ? "" : tc.getId());
                call.put("type", "function");
                call.put("function", fn);
                calls.add(call);
            }
            msg.put("tool_calls", calls);
        }
        return msg;
    }

    // ---------- 公共请求 ----------

    /** 非流式 POST,返回完整响应体;非 2xx 抛异常(附响应片段) */
    protected String postJson(String url, Map<String, Object> body, String token) {
        try {
            HttpRequest.Builder rb = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(600))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)));
            if (token != null && !token.isBlank()) {
                rb.header("Authorization", "Bearer " + token);
            }
            HttpResponse<String> resp = httpClient.send(rb.build(),
                    HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new RuntimeException("HTTP " + resp.statusCode() + ": "
                        + abbreviate(resp.body()));
            }
            return resp.body();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("请求大模型服务失败: " + e.getMessage(), e);
        }
    }

    /** 流式 POST:200 后按行回调 onLine;非 2xx 抛异常 */
    protected void postLines(String url, Map<String, Object> body, String token,
                             Consumer<String> onLine) {
        try {
            HttpRequest.Builder rb = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMinutes(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)));
            if (token != null && !token.isBlank()) {
                rb.header("Authorization", "Bearer " + token);
            }
            HttpResponse<Stream<String>> resp = httpClient.send(rb.build(),
                    HttpResponse.BodyHandlers.ofLines());
            if (resp.statusCode() >= 400) {
                String err = resp.body().limit(5).reduce("", (a, b) -> a + b);
                throw new RuntimeException("HTTP " + resp.statusCode() + ": " + abbreviate(err));
            }
            try (Stream<String> lines = resp.body()) {
                lines.forEach(line -> {
                    if (!line.isBlank()) {
                        onLine.accept(line);
                    }
                });
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("请求大模型服务失败: " + e.getMessage(), e);
        }
    }

    // ---------- 模板方法:带工具的非流式对话 ----------

    @Override
    public ChatResult chatWithTools(List<ChatMessage> messages, List<ToolDef> tools) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", modelName());
        body.put("stream", false);
        List<Map<String, Object>> payload = new ArrayList<>();
        for (ChatMessage m : messages) {
            payload.add(serializeMessage(m));
        }
        body.put("messages", payload);
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools.stream().map(ToolDef::toOpenAiTool).toList());
        }
        customizeChatBody(body);
        JsonNode root = parse(postJson(chatUrl(), body, authToken()));
        String content = extractContent(root);
        List<AiToolCall> calls = parseToolCalls(root);
        ChatResult result = new ChatResult(content, calls);
        result.setUsage(extractUsage(root));
        return result;
    }

    /** 子类可覆写:定制请求体(如推理参数优化) */
    protected void customizeChatBody(Map<String, Object> body) {
    }

    /** 子类提供:模型名 */
    protected abstract String modelName();

    /** 子类提供:对话端点 */
    protected abstract String chatUrl();

    /** 子类提供:请求令牌(如 Bearer),无则返回 null */
    protected abstract String authToken();

    /** 通用 JSON 解析 */
    protected JsonNode parse(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new RuntimeException("AI 响应解析失败: " + e.getMessage(), e);
        }
    }

    private String abbreviate(String s) {
        String t = s == null ? "" : s.replace("\n", " ").trim();
        return t.length() > 300 ? t.substring(0, 300) + "..." : t;
    }
}
