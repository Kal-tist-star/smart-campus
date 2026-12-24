package com.smartcampus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 学业预警记录。
 *
 * <p>单独建表而不是只写 notification：通知表是"一次性消息"，无法按学期反查、
 * 无法记录当次计算出的 GPA/挂科数，前端列表也没法稳定排序，因此预警结果独立持久化，
 * 通知只作为"提醒辅导员"的派生动作。</p>
 */
@Data
@TableName("warning")
public class Warning {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 学生ID，指向 student.id */
    private Long studentId;

    /** 加权绩点（0~4，两位小数）；无任何有效成绩的学生不产生预警，因此实际不会为 null */
    private BigDecimal gpa;

    /** 挂科门数：有效选课 + 已录成绩 + score < 60 */
    private Integer failCount;

    /** 个性化预警文案（LLM 生成，失败时回落本地模板） */
    private String content;

    /** 学期标识，如 2026-2027-1；与 student_id 共同构成幂等键 */
    private String semester;

    /** 是否已推送站内通知：1=已推送，避免定时任务每天重复刷屏 */
    private Integer notified;

    /** 最近一次检测时间（命中时每次刷新，便于看"上次评估于何时"） */
    private LocalDateTime createTime;
}
