package com.smartcampus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("clazz")
public class Clazz {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    private Long majorId;

    private String grade;

    /** 班级导师(辅导员)教师ID,指向 teacher.id;不新增顶层角色 */
    private Long counselorId;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
