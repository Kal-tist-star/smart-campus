package com.smartcampus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** AI 会话：一个用户可有多条会话，消息落在 ai_message */
@Data
@TableName("ai_conversation")
public class AiConversation {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String username;

    private String title;

    private LocalDateTime lastMessageAt;

    private Integer deleted;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
