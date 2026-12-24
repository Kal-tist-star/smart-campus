package com.smartcampus.dto;

import lombok.Data;

import java.time.LocalDateTime;

/** 会话列表项 */
@Data
public class ConversationView {

    private Long id;

    private String title;

    private LocalDateTime lastMessageAt;

    private LocalDateTime createTime;
}
