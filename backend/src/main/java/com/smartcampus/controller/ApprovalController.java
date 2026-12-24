package com.smartcampus.controller;

import com.smartcampus.annotation.OperationLog;
import com.smartcampus.common.Result;
import com.smartcampus.dto.ApprovalDecisionRequest;
import com.smartcampus.dto.ApprovalDraft;
import com.smartcampus.dto.ApprovalSubmitRequest;
import com.smartcampus.dto.ApprovalView;
import com.smartcampus.service.ApprovalAiService;
import com.smartcampus.service.ApprovalService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/approvals")
public class ApprovalController {

    private final ApprovalService approvalService;
    private final ApprovalAiService approvalAiService;

    public ApprovalController(ApprovalService approvalService,
                             ApprovalAiService approvalAiService) {
        this.approvalService = approvalService;
        this.approvalAiService = approvalAiService;
    }

    /**
     * AI 生成申请理由：body { type:"COURSE_DROP|COURSE_ADD|LEAVE", context:"课程名/时间", extra:"" }。
     * 学生可编辑生成结果后再提交，不直接落库。
     */
    @PreAuthorize("hasRole('STUDENT')")
    @PostMapping("/generate-reason")
    public Result<Map<String, Object>> generateReason(@RequestBody Map<String, Object> body) {
        String type = body.get("type") == null ? null : String.valueOf(body.get("type"));
        String context = body.get("context") == null ? null : String.valueOf(body.get("context"));
        String extra = body.get("extra") == null ? null : String.valueOf(body.get("extra"));
        return Result.ok(approvalAiService.generateReason(type, context, extra));
    }

    /**
     * AI 审批摘要：汇总该学生历史申请并给出建议。
     * 前端在点击「AI 建议」时按需调用，不参与列表首屏加载。
     */
    @OperationLog("核对审批摘要")
    @GetMapping("/ai-summary/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER','COUNSELOR')")
    public Result<Map<String, Object>> aiSummary(@PathVariable Long id, Authentication authentication) {
        approvalService.detail(id, authentication.getName());
        return Result.ok(approvalAiService.summarize(id, authentication.getName()));
    }

    /** 学生提交退课/补选/请假申请 */
    @PostMapping
    @OperationLog("提交审批")
    public Result<ApprovalView> submit(@RequestBody ApprovalSubmitRequest request,
                                       Authentication authentication) {
        if (authentication.getAuthorities().stream().noneMatch(a -> "ROLE_STUDENT".equals(a.getAuthority())))
            throw new com.smartcampus.common.ForbiddenException("仅学生账号可发起教务申请");
        return Result.ok(approvalService.submit(authentication.getName(), request));
    }

    /** 表单预览：不生成正式申请，返回影响/审批链/规则 */
    @PreAuthorize("hasRole('STUDENT')")
    @OperationLog("核验审批预览")
    @PostMapping("/preview")
    public Result<ApprovalDraft> preview(@RequestBody ApprovalSubmitRequest request,
                                         Authentication authentication) {
        return Result.ok(approvalService.preview(authentication.getName(), request));
    }

    /** 我的申请 */
    @GetMapping("/mine")
    public Result<List<ApprovalView>> mine(@RequestParam(required = false) String status,
                                           Authentication authentication) {
        return Result.ok(approvalService.listMine(authentication.getName(), status));
    }

    /** 待我审批 */
    @GetMapping("/pending")
    public Result<List<ApprovalView>> pending(Authentication authentication) {
        return Result.ok(approvalService.pending(authentication.getName()));
    }

    /** 我已处理 */
    @GetMapping("/history")
    public Result<List<ApprovalView>> history(Authentication authentication) {
        return Result.ok(approvalService.history(authentication.getName()));
    }

    /** 管理员查看全部 */
    @GetMapping("/all")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<List<ApprovalView>> all(Authentication authentication) {
        return Result.ok(approvalService.all(authentication.getName()));
    }

    /** 申请详情 */
    @OperationLog("查看申请详情")
    @GetMapping("/{id}")
    public Result<ApprovalView> detail(@PathVariable Long id, Authentication authentication) {
        return Result.ok(approvalService.detail(id, authentication.getName()));
    }

    /** 学生撤回 */
    @PostMapping("/{id}/cancel")
    @OperationLog("撤回申请")
    public Result<ApprovalView> cancel(@PathVariable Long id, Authentication authentication) {
        return Result.ok(approvalService.cancel(id, authentication.getName()));
    }

    /** 审批通过 */
    @PostMapping("/{id}/approve")
    @OperationLog("审批通过")
    public Result<ApprovalView> approve(@PathVariable Long id,
                                        @RequestBody(required = false) ApprovalDecisionRequest request,
                                        Authentication authentication) {
        String comment = request == null ? null : request.getComment();
        return Result.ok(approvalService.approve(id, authentication.getName(), comment));
    }

    /** 审批拒绝（意见必填） */
    @PostMapping("/{id}/reject")
    @OperationLog("审批拒绝")
    public Result<ApprovalView> reject(@PathVariable Long id,
                                       @RequestBody(required = false) ApprovalDecisionRequest request,
                                       Authentication authentication) {
        String comment = request == null ? null : request.getComment();
        return Result.ok(approvalService.reject(id, authentication.getName(), comment));
    }
}
