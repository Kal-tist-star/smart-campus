package com.smartcampus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.common.NotFoundException;
import com.smartcampus.dto.ChatMessage;
import com.smartcampus.dto.ConversationView;
import com.smartcampus.dto.KbSource;
import com.smartcampus.dto.MessageView;
import com.smartcampus.entity.AiConversation;
import com.smartcampus.entity.AiMessage;
import com.smartcampus.mapper.AiConversationMapper;
import com.smartcampus.mapper.AiMessageMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** AI 会话与消息持久化；多轮上下文只取最近 N 条 user/assistant 文本 */
@Slf4j
@Service
public class AiConversationService {

    private final AiConversationMapper conversationMapper;
    private final AiMessageMapper messageMapper;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AiConversationService(AiConversationMapper conversationMapper,
                                 AiMessageMapper messageMapper) {
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
    }

    public AiConversation create(String username, String title) {
        AiConversation c = new AiConversation();
        c.setUsername(username);
        c.setTitle(truncate(title == null || title.isBlank() ? "新对话" : title, 30));
        c.setLastMessageAt(LocalDateTime.now());
        c.setDeleted(0);
        conversationMapper.insert(c);
        return c;
    }

    /** 聊天接口用：没有 conversationId 就新建；有则校验归属 */
    public AiConversation resolveOrCreate(Long id, String username, String firstMessage) {
        if (id == null) {
            return create(username, firstMessage);
        }
        return requireOwned(id, username);
    }

    public void saveUserMessage(Long conversationId, String content) {
        AiMessage m = new AiMessage();
        m.setConversationId(conversationId);
        m.setRole("user");
        m.setContent(content);
        m.setCreateTime(LocalDateTime.now());
        messageMapper.insert(m);
        touch(conversationId);
    }

    public void saveAssistantMessage(Long conversationId, String content,
                                     List<KbSource> sources,
                                     List<Map<String, Object>> cards) {
        AiMessage m = new AiMessage();
        m.setConversationId(conversationId);
        m.setRole("assistant");
        m.setContent(content);
        m.setSourcesJson(writeJson(sourceMeta(sources)));
        m.setCardJson(writeJson(cards));
        m.setCreateTime(LocalDateTime.now());
        messageMapper.insert(m);
        touch(conversationId);
    }

    // 动态公告的受众和正文可能已变更，历史记录与模型上下文均不回放旧摘录。
    private boolean dynamicNotice(AiMessage m) {
        return "assistant".equals(m.getRole()) && ((m.getSourcesJson()!=null && m.getSourcesJson().contains("notice/"))
                || (m.getCardJson()!=null && m.getCardJson().contains("/notices")));
    }

    /** 多轮上下文：最近 limit 条 user/assistant 文本，按时间正序 */
    public List<ChatMessage> loadHistory(Long conversationId, String username, int limit) {
        requireOwned(conversationId, username);
        List<AiMessage> list = messageMapper.selectList(new LambdaQueryWrapper<AiMessage>()
                .eq(AiMessage::getConversationId, conversationId)
                .in(AiMessage::getRole, List.of("user", "assistant"))
                .orderByDesc(AiMessage::getId)
                .last("LIMIT " + Math.max(1, Math.min(limit, 50))));
        Collections.reverse(list);
        List<ChatMessage> result = new ArrayList<>();
        for (AiMessage m : list) {
            if (dynamicNotice(m) || m.getContent() == null || m.getContent().isBlank()) {
                continue;
            }
            result.add(new ChatMessage(m.getRole(), truncate(m.getContent(), 1000)));
        }
        return result;
    }

    public List<ConversationView> list(String username) {
        List<AiConversation> list = conversationMapper.selectList(new LambdaQueryWrapper<AiConversation>()
                .eq(AiConversation::getUsername, username)
                .eq(AiConversation::getDeleted, 0)
                .orderByDesc(AiConversation::getLastMessageAt)
                .last("LIMIT 50"));
        return list.stream().map(c -> {
            ConversationView v = new ConversationView();
            v.setId(c.getId());
            v.setTitle(c.getTitle());
            v.setLastMessageAt(c.getLastMessageAt());
            v.setCreateTime(c.getCreateTime());
            return v;
        }).toList();
    }

    public List<MessageView> messages(Long id, String username) {
        requireOwned(id, username);
        List<AiMessage> list = messageMapper.selectList(new LambdaQueryWrapper<AiMessage>()
                .eq(AiMessage::getConversationId, id)
                .orderByAsc(AiMessage::getId));
        List<MessageView> result = new ArrayList<>();
        for (AiMessage m : list) {
            MessageView v = new MessageView();
            v.setId(m.getId());
            v.setRole(m.getRole());
            boolean refresh=dynamicNotice(m);
            v.setContent(refresh?"公告可能有变更，请到公告通知查看当前原文。":m.getContent());
            v.setSources(refresh?List.of():parseList(m.getSourcesJson()));
            v.setCards(refresh?List.of():parseList(m.getCardJson()));
            v.setCreateTime(m.getCreateTime());
            result.add(v);
        }
        return result;
    }

    public void rename(Long id, String username, String title) {
        requireOwned(id, username);
        if (title == null || title.isBlank()) {
            throw new RuntimeException("会话标题不能为空");
        }
        conversationMapper.update(null, new LambdaUpdateWrapper<AiConversation>()
                .eq(AiConversation::getId, id)
                .set(AiConversation::getTitle, truncate(title, 30)));
    }

    public void delete(Long id, String username) {
        requireOwned(id, username);
        conversationMapper.update(null, new LambdaUpdateWrapper<AiConversation>()
                .eq(AiConversation::getId, id)
                .set(AiConversation::getDeleted, 1));
    }

    /**
     * 会话归属校验（T-1.9 越权语义收口）。
     *
     * <p>修复前「他人会话 / 已软删除 / 不存在」三种形态共用一条裸 RuntimeException，
     * 落到 HTTP 200 + code=500，越权与不存在混为一谈；调用方既无法区分，也无法据状态码做处理。
     * 现在拆成两个语义：
     * <ul>
     *   <li>不存在或已软删除 → {@link NotFoundException}（404）：对调用方而言等同「查不到」，
     *       不暴露该 id 是否曾经存在；</li>
     *   <li>存在但归属他人 → {@link ForbiddenException}（403）：身份合法但不拥有该资源。</li>
     * </ul>
     */
    private AiConversation requireOwned(Long id, String username) {
        AiConversation c = conversationMapper.selectById(id);
        if (c == null || (c.getDeleted() != null && c.getDeleted() == 1)) {
            throw new NotFoundException("会话不存在");
        }
        // 2026-11-02 G5 审查：库是 utf8mb4_general_ci（登录名大小写不敏感），
        // 这里若用区分大小写的 equals，以 "S001" 登录的用户会「列表看得到自己的会话、点进去 403」。
        if (c.getUsername() == null || !c.getUsername().equalsIgnoreCase(username)) {
            throw new ForbiddenException("无权访问他人会话");
        }
        return c;
    }

    private void touch(Long conversationId) {
        conversationMapper.update(null, new LambdaUpdateWrapper<AiConversation>()
                .eq(AiConversation::getId, conversationId)
                .set(AiConversation::getLastMessageAt, LocalDateTime.now()));
    }

    private List<Map<String, Object>> sourceMeta(List<KbSource> sources) {
        if (sources == null || sources.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (KbSource s : sources) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("title", s.getTitle());
            m.put("source", s.getSource());
            m.put("score", s.getScore());
            result.add(m);
        }
        return result;
    }

    private String writeJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("AI 消息 JSON 序列化失败: {}", e.getMessage());
            return null;
        }
    }

    private List<Map<String, Object>> parseList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception e) {
            log.warn("AI 消息 JSON 解析失败: {}", e.getMessage());
            return List.of();
        }
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
