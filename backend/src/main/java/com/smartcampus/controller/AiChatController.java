package com.smartcampus.controller;

import com.smartcampus.annotation.OperationLog;
import com.smartcampus.common.Result;
import com.smartcampus.dto.ChatRequest;
import com.smartcampus.dto.ChatResponse;
import com.smartcampus.entity.AiChatLog;
import com.smartcampus.service.AiChatLogService;
import com.smartcampus.service.AiChatService;
import com.smartcampus.service.AiSuggestionService;
import com.smartcampus.service.DocumentTextExtractor;
import com.smartcampus.service.KbService;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

@RestController
@RequestMapping("/api/ai")
public class AiChatController {

    private final AiChatService aiChatService;
    private final KbService kbService;
    private final AiChatLogService aiChatLogService;
    private final AiSuggestionService aiSuggestionService;
    private final DocumentTextExtractor documentTextExtractor;
    private final ExecutorService aiChatExecutor;

    public AiChatController(AiChatService aiChatService, KbService kbService,
                            AiChatLogService aiChatLogService,
                            AiSuggestionService aiSuggestionService,
                            DocumentTextExtractor documentTextExtractor,
                            ExecutorService aiChatExecutor) {
        this.aiChatService = aiChatService;
        this.kbService = kbService;
        this.aiChatLogService = aiChatLogService;
        this.aiSuggestionService = aiSuggestionService;
        this.documentTextExtractor = documentTextExtractor;
        this.aiChatExecutor = aiChatExecutor;
    }

    /** 智能问答(检索增强),返回回答与引用来源 */
    @PreAuthorize("hasAnyRole('STUDENT','ADMIN')")
    @PostMapping("/chat")
    public Result<ChatResponse> chat(@RequestBody ChatRequest request) {
        return Result.ok(aiChatService.chat(request.getMessage(), request.getConversationId()));
    }

    /** 自然语言数据查询/办事(Function Calling) */
    @PreAuthorize("hasRole('STUDENT')")
    @PostMapping("/chat/func")
    public Result<ChatResponse> chatFunc(@RequestBody ChatRequest request) {
        return Result.ok(aiChatService.chatWithFunction(request.getMessage(), request.getConversationId()));
    }

    /**
     * 统一智能入口：自动判断意图后分发到 RAG / Function Calling / 普通对话。
     * 响应体中 intent 字段返回本次路由结果（rag/function/chat），前端可据此显示标签。
     */
    @PreAuthorize("hasAnyRole('STUDENT','ADMIN')")
    @PostMapping("/chat/unified")
    public Result<ChatResponse> chatUnified(@RequestBody ChatRequest request) {
        return Result.ok(aiChatService.unifiedChat(request.getMessage(), request.getConversationId()));
    }

    /** 确定性选课入口：返回聊天内可选课程卡 + 去选课按钮 */
    @PreAuthorize("hasRole('STUDENT')")
    @PostMapping("/course-options")
    public Result<ChatResponse> courseOptions(@RequestBody ChatRequest request) {
        return Result.ok(aiChatService.courseOptions(
                request.getMessage(), request.getConversationId(), request.getCourseName()));
    }

    /**
     * 智能问答 SSE 流式输出(打字机效果):
     * meta(知识库来源) → delta(增量文本,多次) → done
     */
    @PreAuthorize("hasAnyRole('STUDENT','ADMIN')")
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStream(@RequestBody ChatRequest request) {
        SseEmitter emitter = new SseEmitter(600_000L);
        // 线程池内无 SecurityContext,先取好提问人
        String username = SecurityContextHolder.getContext().getAuthentication().getName();
        aiChatExecutor.execute(() -> aiChatService.streamChat(
                request.getMessage(), request.getConversationId(), username, emitter));
        return emitter;
    }

    /** 助手页“下一步”卡：规则驱动 */
    @GetMapping("/suggestions")
    public Result<List<Map<String, Object>>> suggestions() {
        String username = SecurityContextHolder.getContext().getAuthentication().getName();
        return Result.ok(aiSuggestionService.suggestions(username));
    }

    /** 我的问答历史 */
    @GetMapping("/logs/mine")
    public Result<List<AiChatLog>> myLogs(@RequestParam(defaultValue = "20") int limit) {
        String username = SecurityContextHolder.getContext().getAuthentication().getName();
        return Result.ok(aiChatLogService.listByUser(username, limit));
    }

    /** 全部问答历史(管理员) */
    @GetMapping("/logs")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<List<AiChatLog>> allLogs(@RequestParam(defaultValue = "100") int limit) {
        return Result.ok(aiChatLogService.listAll(limit));
    }

    @GetMapping("/logs/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @OperationLog("按事件号核查 AI 审计")
    public Result<AiChatLog> event(@org.springframework.web.bind.annotation.PathVariable Long id) {
        return Result.ok(aiChatLogService.event(id));
    }

    /** 服务商对比统计(管理员):次数/平均耗时/token,供对比实验 */
    @GetMapping("/stats")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<List<Map<String, Object>>> stats() {
        return Result.ok(aiChatLogService.stats());
    }

    /** 知识库状态(是否就绪/片段数量)。只读快照，不会触发初始化 */
    @GetMapping("/kb/status")
    public Result<Map<String, Object>> kbStatus() {
        return Result.ok(kbService.status());
    }

    /** 清空并重建知识库(仅管理员) */
    @PostMapping("/kb/rebuild")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Map<String, Object>> kbRebuild() {
        return Result.ok(kbService.rebuild());
    }

    /**
     * 上传文档并增量入库(仅管理员)：PDF / Word(docx) / txt / md。
     * 解析 → 切分 → bge-m3 向量化 → 按文件名覆盖旧片段，其它来源不受影响。
     */
    @PostMapping("/kb/upload")
    @PreAuthorize("hasRole('ADMIN')")
    @OperationLog("知识库上传文档")
    public Result<Map<String, Object>> kbUpload(@RequestParam("file") MultipartFile file,
                                                @RequestParam(defaultValue = "false") boolean publicForCampus) {
        String fileName = file.getOriginalFilename();
        if (fileName == null || fileName.isBlank()) {
            fileName = "未命名文档";
        }
        String text = documentTextExtractor.extract(file);
        return Result.ok(kbService.ingestDocument(fileName, text, publicForCampus));
    }

    /** 已索引文档清单(仅管理员)：按来源聚合片段数 */
    @GetMapping("/kb/documents")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<List<Map<String, Object>>> kbDocuments() {
        return Result.ok(kbService.documents());
    }

    /**
     * 对话满意度评价：body { logId: 123, rating: 1|0 }。
     * 1=👍 / 0=👎，仅能评价本人问答。
     */
    @PostMapping("/rate")
    public Result<Boolean> rate(@RequestBody Map<String, Object> body) {
        Long logId = asLong(body.get("logId"));
        Integer rating = asInt(body.get("rating"));
        String username = SecurityContextHolder.getContext().getAuthentication().getName();
        return Result.ok(aiChatLogService.rate(logId, username, rating));
    }

    /** 满意度统计(仅管理员)：已评价数 / 好评 / 差评 / 好评率 */
    @GetMapping("/rating-stats")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Map<String, Object>> ratingStats() {
        return Result.ok(aiChatLogService.ratingStats());
    }

    /** 前端 JSON 数字可能是 Integer/Long/Double，统一转 Long */
    private static Long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null || String.valueOf(value).isBlank()) {
            return null;
        }
        return Long.valueOf(String.valueOf(value).trim());
    }

    private static Integer asInt(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value == null || String.valueOf(value).isBlank()) {
            return null;
        }
        return Integer.valueOf(String.valueOf(value).trim());
    }
}
