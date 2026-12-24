package com.smartcampus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartcampus.config.CurrentSemester;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Notice;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Student;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.NoticeMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.StudentMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 助手页“下一步”卡：规则驱动，不编造截止日期。
 * 优先展示待审批申请，其次学分/成绩/公告。
 */
@Service
public class AiSuggestionService {

    private final StudentMapper studentMapper;
    private final SelectionMapper selectionMapper;
    private final CourseMapper courseMapper;
    private final NoticeMapper noticeMapper;
    private final ApprovalService approvalService;
    private final SelectionService selectionService;
    private final CurrentSemester currentSemester;

    public AiSuggestionService(StudentMapper studentMapper, SelectionMapper selectionMapper,
                               CourseMapper courseMapper, NoticeMapper noticeMapper,
                               ApprovalService approvalService, SelectionService selectionService,
                               CurrentSemester currentSemester) {
        this.studentMapper = studentMapper;
        this.selectionMapper = selectionMapper;
        this.courseMapper = courseMapper;
        this.noticeMapper = noticeMapper;
        this.approvalService = approvalService;
        this.selectionService = selectionService;
        this.currentSemester = currentSemester;
    }

    public List<Map<String, Object>> suggestions(String username) {
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, username));
        if (student == null) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();

        int pending = approvalService.listMine(username, "PENDING").size();
        if (pending > 0) {
            result.add(card("approval", "你有 " + pending + " 个申请在审批中",
                    "查看审批进度与意见", "我的申请到哪了"));
        }

        List<Selection> mine = selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, student.getId())
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE));
        double totalCredit = 0;
        int scored = 0;
        for (Selection s : mine) {
            Course c = courseMapper.selectById(s.getCourseId());
            if (c == null) {
                continue;
            }
            if (currentSemester.isCurrent(c.getSemester()) && c.getCredit() != null) {
                totalCredit += c.getCredit();
            }
            if (s.getScore() != null) {
                scored++;
            }
        }
        if (totalCredit < 30) {
            result.add(card("course", "本学期已选 " + trim(totalCredit) + " 学分",
                    "还可以选 " + trim(30 - totalCredit) + " 学分", "推荐一门周三下午的课"));
        }
        if (scored > 0) {
            double gpa = selectionService.getGpa(student.getId());
            result.add(card("score", "成绩已更新",
                    "当前 GPA " + String.format("%.2f", gpa), "我各科成绩和绩点是多少"));
        }

        LambdaQueryWrapper<Notice> noticeQuery = new LambdaQueryWrapper<Notice>()
                .ge(Notice::getCreateTime, LocalDateTime.now().minusDays(7))
                .and(w -> w.isNull(Notice::getTargetType)
                        .or().eq(Notice::getTargetType, "")
                        .or().eq(Notice::getTargetType, "ALL")
                        .or().eq(Notice::getTargetType, "STUDENT"));
        Long newNotices = noticeMapper.selectCount(noticeQuery);
        if (newNotices != null && newNotices > 0) {
            result.add(card("notice", newNotices + " 条新公告",
                    "查看与选课/考试相关的最新通知", "最近有什么公告"));
        }
        return result.stream().limit(3).toList();
    }

    private Map<String, Object> card(String type, String title, String desc, String prompt) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type);
        m.put("title", title);
        m.put("desc", desc);
        m.put("prompt", prompt);
        return m;
    }

    private String trim(double d) {
        return java.math.BigDecimal.valueOf(d).setScale(2, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
    }
}
