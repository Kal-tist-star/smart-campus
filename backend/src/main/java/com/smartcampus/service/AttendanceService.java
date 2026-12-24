package com.smartcampus.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.smartcampus.dto.AttendanceSignRequest;
import com.smartcampus.entity.Attendance;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 考勤：教师点名、学生出勤率、课程统计、请假联动 */
public interface AttendanceService extends IService<Attendance> {

    /** 批量签到（存在即更新，不存在则插入） */
    int sign(Long courseId, LocalDate attendDate, String section, List<AttendanceSignRequest.Record> records);

    /** 某课程某日的点名名单（含未录入的学生） */
    default List<Map<String, Object>> byCourse(Long courseId, LocalDate date) {
        return byCourse(courseId, date, null);
    }

    List<Map<String, Object>> byCourse(Long courseId, LocalDate date, String section);

    /** 学生本人各课程出勤率；courseId 为空时返回全部已选课程 */
    List<Map<String, Object>> mine(Long studentId, Long courseId);

    /** 课程内每个学生的出勤统计 */
    List<Map<String, Object>> stats(Long courseId);

    /**
     * 请假审批通过：把 dateStart~dateEnd 内与课程上课星期匹配的日期标记为 leave，不存在则插入。
     *
     * @return 受影响的考勤条数
     */
    int markLeave(Long studentId, Long courseId, LocalDate dateStart, LocalDate dateEnd, String section, String remark);
}
