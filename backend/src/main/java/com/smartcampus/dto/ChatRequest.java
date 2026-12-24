package com.smartcampus.dto;

import lombok.Data;

@Data
public class ChatRequest {

    private String message;

    /** 会话ID；为空时后端自动新建会话 */
    private Long conversationId;

    /** 确定性选课入口使用：学生点名的课程名；为空表示查看全部可选课程 */
    private String courseName;
}
