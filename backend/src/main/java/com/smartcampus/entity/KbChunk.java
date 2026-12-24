package com.smartcampus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 知识库片段(文本 + bge-m3 向量 JSON),用于 RAG 检索
 */
@Data
@TableName("kb_chunk")
public class KbChunk {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 片段标题(如:选课管理-选课冲突检测 / 教务公告:xxx) */
    private String title;

    /** 来源(kb/选课管理.md / notice) */
    private String source;

    /** 片段文本 */
    private String content;

    /** bge-m3 嵌入向量,JSON 数组字符串 */
    private String embedding;
}
