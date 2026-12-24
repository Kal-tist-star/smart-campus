package com.smartcampus.dto;

import lombok.Data;

import java.time.LocalDate;
import java.util.List;

/** 教师批量签到请求 */
@Data
public class AttendanceSignRequest {

    private Long courseId;

    /** 上课日期，前端传 yyyy-MM-dd */
    private LocalDate attendDate;

    /** 节次，如 1-2；不传则由后端按课程节次补齐 */
    private String section;

    private List<Record> records;

    @Data
    public static class Record {

        private Long studentId;

        /** present/absent/leave */
        private String status;

        private String remark;
    }
}
