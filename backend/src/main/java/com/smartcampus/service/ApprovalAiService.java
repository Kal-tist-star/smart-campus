package com.smartcampus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartcampus.ai.LlmClient;
import com.smartcampus.dto.ChatMessage;
import com.smartcampus.entity.ApprovalRequest;
import com.smartcampus.mapper.ApprovalRequestMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 审批场景的 AI 辅助能力：
 * <ul>
 *   <li>申请理由生成：学生填写退课/补选/请假表单时一键生成规范理由；</li>
 *   <li>审批摘要：辅导员查看待审批申请时，汇总该学生历史申请行为并给出建议。</li>
 * </ul>
 * 两个能力都遵循「模型可用则用模型、不可用则确定性降级」：
 * 本地 Ollama 未启动或云端未配置 Key 时返回模板化结果，不把页面卡死。
 */
@Slf4j
@Service
public class ApprovalAiService {

    /** 单次 LLM 调用最多等 20 秒，超时即降级 */
    // qwen3 系列会先输出思考段，20 秒在 8G 笔记本上常常不够；放宽到 90 秒，失败仍走模板降级
    private static final long LLM_TIMEOUT_SECONDS = 90L;

    private final List<LlmClient> llmClients;
    private final ApprovalRequestMapper approvalRequestMapper;
    private final com.smartcampus.mapper.UserMapper users;

    public ApprovalAiService(List<LlmClient> llmClients,
                             ApprovalRequestMapper approvalRequestMapper, com.smartcampus.mapper.UserMapper users) {
        this.users = users;
        this.llmClients = llmClients;
        this.approvalRequestMapper = approvalRequestMapper;
    }

    // ---------- 申请理由生成 ----------

    /**
     * 生成申请理由。
     *
     * @param type    申请类型：COURSE_DROP/COURSE_ADD/LEAVE（兼容 WITHDRAW/SUPPLEMENT 写法）
     * @param context 场景上下文：课程名、请假时间等
     * @param extra   学生补充说明，可为空
     */
    public Map<String, Object> generateReason(String type, String context, String extra) {
        String normalized = normalizeType(type);
        String ctx = safe(context);
        String system = "你是高校教务系统的申请理由助手。请用第一人称写一段正式、具体、诚恳的中文申请理由，"
                + "长度 60-120 字。严格要求：只输出申请理由正文本身，不要标题、不要解释、不要复述任务要求、"
                + "不要输出思考过程或分析，不要编造未提供的事实。";
        String user = "申请类型：" + label(normalized)
                + "\n场景信息：" + (ctx.isBlank() ? "未提供" : ctx)
                + "\n补充说明：" + (safe(extra).isBlank() ? "无" : safe(extra));
        String fallback = fallbackReason(normalized, ctx, extra);
        String reason = callModel(system, user, fallback);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reason", reason);
        data.put("type", normalized);
        data.put("degraded", reason.equals(fallback));
        return data;
    }

    // ---------- 审批摘要 ----------

    /** 汇总某条申请背后的学生历史行为，给出审批建议 */
    public Map<String, Object> summarize(Long requestId, String operator) {
        ApprovalRequest request = approvalRequestMapper.selectById(requestId);
        if (request == null) {
            throw new IllegalArgumentException("申请不存在");
        }
        var actor = users.selectOne(new LambdaQueryWrapper<com.smartcampus.entity.User>()
                .eq(com.smartcampus.entity.User::getUsername, operator));
        List<ApprovalRequest> history = new ArrayList<>();
        if (request.getStudentId() != null) {
            history = approvalRequestMapper.selectList(new LambdaQueryWrapper<ApprovalRequest>()
                    .eq(ApprovalRequest::getStudentId, request.getStudentId())
                    .inSql(!"ADMIN".equals(actor.getRole()), ApprovalRequest::getId,
                            "select request_id from approval_step where approver_id=" + actor.getId())
                    .orderByDesc(ApprovalRequest::getId)
                    .last("LIMIT 10"));
        }
        int withdraw = 0, leave = 0, supplement = 0, approved = 0, rejected = 0;
        for (ApprovalRequest h : history) {
            String type = normalizeType(h.getType());
            if ("LEAVE".equals(type)) {
                leave++;
            } else if ("COURSE_ADD".equals(type)) {
                supplement++;
            } else if ("COURSE_DROP".equals(type)) {
                withdraw++;
            }
            if ("APPROVED".equals(h.getStatus())) {
                approved++;
            } else if ("REJECTED".equals(h.getStatus())) {
                rejected++;
            }
        }

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("total", history.size());
        stats.put("withdraw", withdraw);
        stats.put("leave", leave);
        stats.put("supplement", supplement);
        stats.put("approved", approved);
        stats.put("rejected", rejected);

        String system = "你是高校辅导员的审批助手。基于学生的历史申请统计和本次申请，"
                + "用 60-100 字给出审批建议：只列待核实的材料与依据，不代替人工结论。"
                + "只输出建议正文，不要客套话。";
        String user = "本次申请：" + safe(request.getTitle()) + "（" + label(normalizeType(request.getType()))
                + "），理由：" + safe(request.getReason())
                + "\n你可查看的最近 " + history.size() + " 条申请：退课 " + withdraw + " 次、请假 " + leave
                + " 次、补选 " + supplement + " 次；已通过 " + approved + " 条、已驳回 " + rejected + " 条。";
        String fallback = fallbackSummary(stats, request);
        String summary = callModel(system, user, fallback);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("requestId", requestId);
        data.put("summary", summary);
        data.put("stats", stats);
        // 仅返回授权范围内的统计，不附带其他申请详情。
        data.put("degraded", summary.equals(fallback));
        return data;
    }

    // ---------- 内部工具 ----------

    /** 优先调用已配置的模型；超时/异常/空白一律返回降级文案 */
    private String callModel(String system, String user, String fallback) {
        LlmClient client = llmClients.stream().filter(c -> "ollama".equalsIgnoreCase(c.name()) && c.isConfigured()).findFirst().orElse(null);
        if (client == null) {
            return fallback;
        }
        try {
            List<ChatMessage> messages = List.of(
                    new ChatMessage("system", system),
                    new ChatMessage("user", user));
            String answer = CompletableFuture
                    .supplyAsync(() -> client.chat(messages))
                    .get(LLM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (answer == null || answer.isBlank()) {
                return fallback;
            }
            return answer.trim().replaceAll("^[\"'“”]+|[\"'“”]+$", "").trim();
        } catch (Exception e) {
            log.warn("审批 AI 调用失败，降级为模板文案: {}", e.getMessage());
            return fallback;
        }
    }

    private static String normalizeType(String type) {
        if (type == null) {
            return "COURSE_DROP";
        }
        String t = type.trim().toUpperCase();
        return switch (t) {
            case "WITHDRAW", "DROP", "COURSE_DROP", "退课" -> "COURSE_DROP";
            case "SUPPLEMENT", "ADD", "COURSE_ADD", "补选" -> "COURSE_ADD";
            case "DEFER" -> "DEFER";
            case "LEAVE", "请假" -> "LEAVE";
            default -> "COURSE_DROP";
        };
    }

    private static String label(String type) {
        return switch (type) {
            case "COURSE_ADD" -> "补选课程";
            case "DEFER" -> "缓考";
            case "LEAVE" -> "请假";
            default -> "退课";
        };
    }

    private static String fallbackReason(String type, String context, String extra) {
        String ctx = context.isBlank() ? "近期学习安排" : context;
        String tail = safe(extra).isBlank() ? "" : "（补充： " + safe(extra) + "）";
        return switch (type) {
            case "COURSE_ADD" -> "本人因培养方案学分要求，需补选" + ctx
                    + "。如获批准，我会按时完成作业与考核。" + tail
                    + "恳请老师审批。";
            case "LEAVE" -> "本人因" + ctx + "，需请假，请假期间将主动补做课程作业，"
                    + "并通过课程平台跟进学习进度，不影响正常考核。" + tail + "恳请老师审批。";
            default -> "本人因" + ctx + "，经与任课教师沟通后，申请退出该课程。"
                    + "退课后将按培养方案重新规划本学期学习计划，保证学分修读进度不受影响。" + tail
                    + "恳请老师审批。";
        };
    }

    private static String fallbackSummary(Map<String, Object> stats, ApprovalRequest request) {
        int total = (int) stats.get("total");
        int approved = (int) stats.get("approved");
        int rejected = (int) stats.get("rejected");
        String conclusion = "请核对申请依据与材料。";
        return conclusion + "本次为" + label(normalizeType(request.getType()))
                + "申请，该生近 " + total + " 条申请中通过 " + approved + " 条、驳回 " + rejected + " 条。";
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }
}
