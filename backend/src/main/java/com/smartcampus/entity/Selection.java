package com.smartcampus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("selection")
public class Selection {

    /** 在修:占本学期学分与课程名额 */
    public static final int STATUS_ACTIVE = 1;

    /** 已退课:记录保留(退课不物理删除),不再占名额/学分,也不出现在选课与成绩名单里 */
    public static final int STATUS_DROPPED = 0;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long studentId;

    private Long courseId;

    private BigDecimal score;

    private String scoreType;

    private Integer status;

    private LocalDateTime selectTime;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
