package com.smartcampus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 考勤记录：教师点名写入，请假审批通过后可自动标记为 leave */
@Data
@TableName("attendance")
public class Attendance {

    /** 出勤 */
    public static final String STATUS_PRESENT = "present";
    /** 缺勤 */
    public static final String STATUS_ABSENT = "absent";
    /** 请假 */
    public static final String STATUS_LEAVE = "leave";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long studentId;

    private Long courseId;

    private LocalDate attendDate;

    /** 节次，如 1-2；为空时统一存空串，避免唯一键对 NULL 失效 */
    private String section;

    private String status;

    private String remark;

    private LocalDateTime createdAt;
}
