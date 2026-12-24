package com.smartcampus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI 问答历史日志(含服务商/模型/耗时/token,供对比实验统计)
 */
@Data
@TableName("ai_chat_log")
public class AiChatLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String username;

    /** 大模型服务商:ollama / deepseek */
    private String provider;

    private String model;

    private String question;

    private String answer;

    /** 使用的工具,如 get_my_gpa */
    private String toolUsed;

    private Integer durationMs;

    private Integer promptTokens;

    private Integer completionTokens;

    private Integer totalTokens;

    /**
     * 执行前快照(JSON 字符串)。L1/L2 写操作进入 handler 之前,
     * 采集相关实体状态落库,用于出问题时回溯与人工补偿。
     */
    private String beforeSnapshot;

    /** 执行后快照(JSON 字符串),与 beforeSnapshot 成对出现 */
    private String afterSnapshot;

    /** 用户满意度评价：1=👍 / 0=👎 / null=未评价 */
    private Integer rating;

    private LocalDateTime createTime;
}
