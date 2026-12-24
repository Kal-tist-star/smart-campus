package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartcampus.common.Result;
import com.smartcampus.entity.Notification;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.UserMapper;
import com.smartcampus.service.NotificationService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService notificationService;
    private final UserMapper userMapper;

    public NotificationController(NotificationService notificationService, UserMapper userMapper) {
        this.notificationService = notificationService;
        this.userMapper = userMapper;
    }

    private Long userId(Authentication authentication) {
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, authentication.getName()));
        if (user == null) {
            throw new RuntimeException("用户不存在");
        }
        return user.getId();
    }

    @GetMapping
    public Result<List<Notification>> list(@RequestParam(defaultValue = "false") boolean unreadOnly,
                                           Authentication authentication) {
        return Result.ok(notificationService.list(userId(authentication), unreadOnly));
    }

    @GetMapping("/unread-count")
    public Result<Long> unreadCount(Authentication authentication) {
        return Result.ok(notificationService.unreadCount(userId(authentication)));
    }

    @PostMapping("/{id}/read")
    public Result<Void> read(@PathVariable Long id, Authentication authentication) {
        notificationService.markRead(id, userId(authentication));
        return Result.ok();
    }

    @PostMapping("/read-all")
    public Result<Void> readAll(Authentication authentication) {
        notificationService.markAllRead(userId(authentication));
        return Result.ok();
    }
}
