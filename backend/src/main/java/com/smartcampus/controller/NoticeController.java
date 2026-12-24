package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartcampus.annotation.OperationLog;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.common.Result;
import com.smartcampus.entity.Notice;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.UserMapper;
import com.smartcampus.service.KbService;
import com.smartcampus.service.NoticeService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/notice")
public class NoticeController {

    private final NoticeService noticeService;
    private final UserMapper userMapper;
    private final KbService kbService;

    public NoticeController(NoticeService noticeService, UserMapper userMapper, KbService kbService) {
        this.noticeService = noticeService;
        this.userMapper = userMapper;
        this.kbService = kbService;
    }

    @GetMapping("/list")
    public Result<List<Notice>> list(Authentication authentication) {
        LambdaQueryWrapper<Notice> wrapper = new LambdaQueryWrapper<>();
        applyAudience(wrapper, authentication);
        wrapper.orderByDesc(Notice::getId);
        return Result.ok(noticeService.list(wrapper));
    }

    @GetMapping("/page")
    public Result<Page<Notice>> page(@RequestParam(defaultValue = "1") long pageNum,
                                     @RequestParam(defaultValue = "10") long pageSize,
                                     @RequestParam(required = false) String keyword,
                                     Authentication authentication) {
        LambdaQueryWrapper<Notice> wrapper = new LambdaQueryWrapper<>();
        wrapper.like(StringUtils.hasText(keyword), Notice::getTitle, keyword);
        applyAudience(wrapper, authentication);
        wrapper.orderByDesc(Notice::getId);
        return Result.ok(noticeService.page(new Page<>(pageNum, pageSize), wrapper));
    }

    @GetMapping("/{id}")
    public Result<Notice> getById(@PathVariable Long id, Authentication authentication) {
        Notice notice = noticeService.getById(id);
        if (notice == null) {
            return Result.ok(null);
        }
        if (!canView(notice, authentication)) {
            // T-1.9 越权语义收口（2026-11-02）：改前裸 RuntimeException → 200/500，改抛 ForbiddenException → 403/403
            throw new ForbiddenException("无权查看该公告");
        }
        return Result.ok(notice);
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    @OperationLog("发布公告")
    public Result<Void> save(@RequestBody Notice notice, Authentication authentication) {
        normalize(notice);
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, authentication.getName()));
        if (user != null) {
            notice.setPublisherId(user.getId());
        }
        noticeService.save(notice);
        // 写路径与知识库索引联动：此前只在启动时全量建索引，新发/改过的公告永远进不了检索
        kbService.refreshNotice(notice);
        return Result.ok();
    }

    @PutMapping
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> update(@RequestBody Notice notice) {
        normalize(notice);
        noticeService.updateById(notice);
        kbService.refreshNotice(notice);
        return Result.ok();
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> delete(@PathVariable Long id) {
        noticeService.removeById(id);
        kbService.removeNotice(id);
        return Result.ok();
    }

    /** 学生只看 ALL/STUDENT，教师只看 ALL/TEACHER；管理员看全部 */
    private void applyAudience(LambdaQueryWrapper<Notice> wrapper, Authentication authentication) {
        String role = roleOf(authentication);
        if ("ADMIN".equals(role)) {
            return;
        }
        String target = "TEACHER".equals(role) ? "TEACHER" : "STUDENT";
        wrapper.and(w -> w.isNull(Notice::getTargetType)
                .or().eq(Notice::getTargetType, "")
                .or().eq(Notice::getTargetType, "ALL")
                .or().eq(Notice::getTargetType, target));
    }

    private boolean canView(Notice notice, Authentication authentication) {
        String role = roleOf(authentication);
        if ("ADMIN".equals(role)) {
            return true;
        }
        String target = notice.getTargetType();
        return target == null || target.isBlank() || "ALL".equals(target) || role.equals(target);
    }

    private String roleOf(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(a -> a.startsWith("ROLE_"))
                .map(a -> a.substring(5))
                .findFirst()
                .orElse("STUDENT");
    }

    private void normalize(Notice notice) {
        if (notice.getTitle() == null || notice.getTitle().isBlank()) {
            throw new RuntimeException("公告标题不能为空");
        }
        if (notice.getContent() == null || notice.getContent().isBlank()) {
            throw new RuntimeException("公告内容不能为空");
        }
        String target = notice.getTargetType();
        if (target == null || target.isBlank()) {
            target = "ALL";
        }
        if (!Set.of("ALL", "STUDENT", "TEACHER").contains(target)) {
            throw new RuntimeException("公告对象只能是 ALL/STUDENT/TEACHER");
        }
        notice.setTargetType(target);
        notice.setTargetValue(null);
    }
}
