package com.smartcampus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartcampus.ai.Usage;
import com.smartcampus.entity.AiChatLog;
import com.smartcampus.mapper.AiChatLogMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 问答历史与用量统计:记录每次问答(服务商/模型/耗时/token),
 * 按服务商聚合生成对比实验数据(论文第5章 本地 vs 云端大模型对比)。
 */
@Slf4j
@Service
public class AiChatLogService {

    private final AiChatLogMapper aiChatLogMapper;

    public AiChatLogService(AiChatLogMapper aiChatLogMapper) {
        this.aiChatLogMapper = aiChatLogMapper;
    }

    /** 记录一次问答;记录失败不影响主流程(问答已成功返回)。返回日志ID供前端满意度评价 */
    public Long save(String username, String provider, String model, String question,
                     String answer, String toolUsed, long durationMs, Usage usage) {
        try {
            AiChatLog log = new AiChatLog();
            log.setUsername(username);
            log.setProvider(provider);
            log.setModel(model);
            boolean blocked = "L3 拦截".equals(model);
            log.setQuestion(blocked ? "L3 · 已拦截" : "已隐藏 · 内容仅保留在本人会话");
            log.setAnswer(blocked ? "仅限授权人员操作，未执行写入" : "已隐藏");
            log.setToolUsed(toolUsed == null ? null : toolUsed.substring(0, Math.min(100, toolUsed.length())));
            log.setDurationMs((int) durationMs);
            int p = usage == null ? 0 : usage.getPromptTokens();
            int c = usage == null ? 0 : usage.getCompletionTokens();
            log.setPromptTokens(p);
            log.setCompletionTokens(c);
            log.setTotalTokens(p + c);
            aiChatLogMapper.insert(log);
            return log.getId();
        } catch (Exception e) {
            log.warn("AI 问答日志记录失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 记录一次「写操作执行审计」(功能B：执行前/后快照)。
     *
     * <p>与普通问答日志区分：provider 固定为 {@code system}，tool_used 记工具名，
     * question 记触发该写操作的申请编号，before/after_snapshot 存 JSON。
     * 写日志失败只 warn，不影响主流程。
     */
    public void saveExecutionAudit(String username, String toolUsed, String question, String answer,
                                   String beforeSnapshot, String afterSnapshot, long durationMs) {
        try {
            AiChatLog log = new AiChatLog();
            log.setUsername(username);
            log.setProvider("system");
            log.setModel("approval-executor");
            log.setQuestion(question);
            log.setAnswer(answer);
            log.setToolUsed(toolUsed);
            log.setBeforeSnapshot(beforeSnapshot);
            log.setAfterSnapshot(afterSnapshot);
            log.setDurationMs((int) durationMs);
            log.setPromptTokens(0);
            log.setCompletionTokens(0);
            log.setTotalTokens(0);
            aiChatLogMapper.insert(log);
        } catch (Exception e) {
            log.warn("执行快照审计日志记录失败: {}", e.getMessage());
        }
    }

    /**
     * 用户对某条回答做满意度评价：1=👍 / 0=👎。
     * 只允许评价本人问答（管理员审计也不代评，保证样本真实）。
     */
    public boolean rate(Long logId, String username, Integer rating) {
        if (logId == null || rating == null || (rating != 0 && rating != 1)) {
            throw new IllegalArgumentException("评价参数不合法：rating 只能是 1 或 0");
        }
        AiChatLog row = aiChatLogMapper.selectById(logId);
        if (row == null) {
            throw new IllegalArgumentException("问答记录不存在");
        }
        if (username != null && !username.equals(row.getUsername())) {
            throw new com.smartcampus.common.ForbiddenException("只能评价自己的问答");
        }
        AiChatLog update = new AiChatLog();
        update.setId(logId);
        update.setRating(rating);
        return aiChatLogMapper.updateById(update) > 0;
    }

    /** 满意度统计：已评价数、好评、差评、好评率（百分比，保留两位） */
    public Map<String, Object> ratingStats() {
        List<AiChatLog> rated = aiChatLogMapper.selectList(new LambdaQueryWrapper<AiChatLog>()
                .isNotNull(AiChatLog::getRating));
        int good = 0;
        int bad = 0;
        for (AiChatLog row : rated) {
            if (row.getRating() != null && row.getRating() == 1) {
                good++;
            } else if (row.getRating() != null && row.getRating() == 0) {
                bad++;
            }
        }
        int total = good + bad;
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", total);
        data.put("good", good);
        data.put("bad", bad);
        data.put("goodRate", total == 0 ? 0D
                : Math.round(good * 10000D / total) / 100D);
        return data;
    }

    /** 某用户最近的问答历史 */
    public List<AiChatLog> listByUser(String username, int limit) {
        return aiChatLogMapper.selectList(new LambdaQueryWrapper<AiChatLog>()
                .eq(AiChatLog::getUsername, username)
                .orderByDesc(AiChatLog::getId)
                .last("LIMIT " + Math.max(1, Math.min(limit, 200))));
    }

    public AiChatLog event(Long id) {
        AiChatLog event = aiChatLogMapper.selectById(id);
        if (event == null) throw new IllegalArgumentException("事件不存在");
        return redact(event);
    }

    private AiChatLog redact(AiChatLog row) {
        row.setUsername("已脱敏");
        row.setBeforeSnapshot(null);
        row.setAfterSnapshot(null);
        if ("L3 拦截".equals(row.getModel())) return row;
        row.setQuestion("已隐藏");
        row.setAnswer("approval-executor".equals(row.getModel())
                ? (String.valueOf(row.getAnswer()).contains("SUCCESS") ? "执行成功" : "执行未完成") : "已隐藏");
        return row;
    }

    /** 最近全部问答历史(管理员) */
    public List<AiChatLog> listAll(int limit) {
        return aiChatLogMapper.selectList(new LambdaQueryWrapper<AiChatLog>()
                .orderByDesc(AiChatLog::getId)
                .last("LIMIT " + Math.max(1, Math.min(limit, 500)))).stream().map(this::redact).toList();
    }

    /**
     * 按 服务商+模型 聚合统计:问答次数/平均耗时/平均与总 token,
     * 直接作为本地与云端大模型对比实验的数据表。
     */
    public List<Map<String, Object>> stats() {
        List<AiChatLog> all = aiChatLogMapper.selectList(null);
        Map<String, List<AiChatLog>> groups = new LinkedHashMap<>();
        for (AiChatLog l : all) {
            groups.computeIfAbsent(l.getProvider() + "|" + (l.getModel() == null ? "" : l.getModel()),
                    k -> new ArrayList<>()).add(l);
        }
        List<Map<String, Object>> result = new ArrayList<>();
        groups.forEach((key, list) -> {
            String[] kv = key.split("\\|", 2);
            long totalMs = 0, totalTokens = 0;
            for (AiChatLog l : list) {
                totalMs += l.getDurationMs() == null ? 0 : l.getDurationMs();
                totalTokens += l.getTotalTokens() == null ? 0 : l.getTotalTokens();
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("provider", kv[0]);
            row.put("model", kv[1]);
            row.put("count", list.size());
            row.put("avgDurationMs", list.isEmpty() ? 0 : totalMs / list.size());
            row.put("totalTokens", totalTokens);
            row.put("avgTotalTokens", list.isEmpty() ? 0 : totalTokens / list.size());
            result.add(row);
        });
        return result;
    }
}
