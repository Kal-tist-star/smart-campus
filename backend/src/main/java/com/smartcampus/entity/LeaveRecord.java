package com.smartcampus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 请假记录：审批通过后由 LeaveHandler 写入 */
@Data
@TableName("leave_record")
public class LeaveRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long requestId;

    private Long studentId;

    private LocalDate startDate;

    private LocalDate endDate;

    private Integer days;

    private String reason;

    private String status;

    private LocalDateTime createTime;
}
