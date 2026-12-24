package com.smartcampus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("course")
public class Course {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    private Double credit;

    private Integer hours;

    private Long teacherId;

    private String nature;

    private String scheduleTime;

    private Integer weekday;

    private Integer sectionStart;

    private Integer sectionEnd;

    private String classroom;

    private Integer capacity;

    private String semester;

    private Integer selectedCount;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
