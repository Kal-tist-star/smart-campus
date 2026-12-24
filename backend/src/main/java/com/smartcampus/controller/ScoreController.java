package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.common.Result;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Teacher;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.service.CourseService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 成绩统计：教师端成绩分布看板。
 *
 * <p>本系统成绩存放在 selection.score 上（选课即成绩载体，无独立 score 表），
 * 因此按 course_id 聚合在修选课记录即可得到真实成绩分布。</p>
 */
@RestController
@RequestMapping("/api/score")
public class ScoreController {

    /** 分数段：与前端柱状图横轴一一对应 */
    private static final String[] RANGES = {"0-59", "60-69", "70-79", "80-89", "90-100"};

    private final SelectionMapper selectionMapper;
    private final TeacherMapper teacherMapper;
    private final CourseService courseService;

    public ScoreController(SelectionMapper selectionMapper, TeacherMapper teacherMapper,
                           CourseService courseService) {
        this.selectionMapper = selectionMapper;
        this.teacherMapper = teacherMapper;
        this.courseService = courseService;
    }

    /**
     * 某课程的成绩分布统计。
     *
     * @return totalCount 有成绩人数 / passCount 及格人数 / passRate 及格率 / avgScore 平均分
     *         / distribution 五个分数段人数 / totalSelected 在修选课总人数（含未录成绩）
     */
    @GetMapping("/stats/{courseId}")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    public Result<Map<String, Object>> stats(@PathVariable Long courseId, Authentication authentication) {
        assertCourseTeacher(courseId, authentication);

        List<Selection> selections = selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getCourseId, courseId)
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE));
        int[] buckets = new int[RANGES.length];
        int total = 0;
        int pass = 0;
        double sum = 0D;
        for (Selection s : selections) {
            BigDecimal score = s.getScore();
            if (score == null) {
                continue;
            }
            double v = score.doubleValue();
            total++;
            sum += v;
            if (v >= 60D) {
                pass++;
            }
            buckets[bucketIndex(v)]++;
        }

        List<Map<String, Object>> distribution = new ArrayList<>(RANGES.length);
        for (int i = 0; i < RANGES.length; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("range", RANGES[i]);
            row.put("count", buckets[i]);
            distribution.add(row);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("courseId", courseId);
        data.put("totalCount", total);
        data.put("totalSelected", selections.size());
        data.put("passCount", pass);
        data.put("passRate", total == 0 ? 0D : round2(pass * 100D / total));
        data.put("avgScore", total == 0 ? 0D : round2(sum / total));
        data.put("distribution", distribution);
        return Result.ok(data);
    }

    /** 分数落在哪个区间：0-59 / 60-69 / 70-79 / 80-89 / 90-100 */
    static int bucketIndex(double score) {
        if (score < 60D) {
            return 0;
        }
        if (score < 70D) {
            return 1;
        }
        if (score < 80D) {
            return 2;
        }
        if (score < 90D) {
            return 3;
        }
        return 4;
    }

    private static double round2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    /** 教师只能查看本人授课课程的统计；管理员不受限制 */
    private void assertCourseTeacher(Long courseId, Authentication authentication) {
        if (courseId == null) {
            throw new IllegalArgumentException("请选择课程");
        }
        boolean admin = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_ADMIN"::equals);
        if (admin) {
            return;
        }
        Course course = courseService.getById(courseId);
        if (course == null) {
            throw new IllegalArgumentException("课程不存在");
        }
        Teacher teacher = teacherMapper.selectOne(new LambdaQueryWrapper<Teacher>()
                .eq(Teacher::getTeacherNo, authentication.getName()));
        if (teacher == null || course.getTeacherId() == null
                || !course.getTeacherId().equals(teacher.getId())) {
            throw new ForbiddenException("只能查看本人授课课程的成绩统计");
        }
    }
}
