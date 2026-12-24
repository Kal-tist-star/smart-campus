package com.smartcampus.dto;

import lombok.Data;

/**
 * 知识库检索命中片段,用于 AI 回答的引用来源展示
 */
@Data
public class KbSource {

    /** 片段标题(如:选课管理-选课冲突检测 / 教务公告:xxx) */
    private String title;

    /** 来源(如:kb/选课管理.md / notice) */
    private String source;

    /** 命中片段内容 */
    private String content;

    /** 余弦相似度,越高越相关(0~1) */
    private double score;
}
