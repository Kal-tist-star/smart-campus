package com.smartcampus.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 会话消息视图：sources/cards 为展示用 JSON */
@Data
public class MessageView {

    private Long id;

    private String role;

    private String content;

    private List<Map<String, Object>> sources;

    private List<Map<String, Object>> cards;

    private LocalDateTime createTime;
}
