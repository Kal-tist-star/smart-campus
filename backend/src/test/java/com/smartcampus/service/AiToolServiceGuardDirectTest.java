package com.smartcampus.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.config.CurrentSemester;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Course;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.NoticeMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.UserMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * AiToolService.requireStudent 角色不足直测（T-0.16 直测，2026-11-17）。
 *
 * <p>requireStudent 是私有守护方法（T-1.9 收口：登录身份不是学生 → 403），这里不走 Web 层，
 * 直接 new AiToolService（依赖全部 Mockito mock，不连库），经以 requireStudent 为前置校验的
 * 公共入口 buildCourseOptionsCard(username, null) 直调触发（courseName 为空时不走查询卡分支，
 * 第一个业务调用就是 requireStudent）。钉死<b>异常类型</b>（ForbiddenException，
 * 不是裸 RuntimeException）与<b>关键消息</b>。
 */
class AiToolServiceGuardDirectTest {

    private StudentMapper studentMapper;
    private SelectionMapper selectionMapper;
    private SelectionService selectionService;
    private CourseService courseService;
    private ApprovalRoutingService approvalRouting;
    private ApprovalService approvalService;
    private CourseRecommendationService recommendationService;
    private NoticeMapper noticeMapper;
    private UserMapper userMapper;

    private AiToolService service;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // requireStudent 按方法引用构造 LambdaQueryWrapper<Student>，手工注册 TableInfo（不触库）
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Student.class);
    }

    @BeforeEach
    void setUp() {
        studentMapper = mock(StudentMapper.class);
        selectionMapper = mock(SelectionMapper.class);
        selectionService = mock(SelectionService.class);
        courseService = mock(CourseService.class);
        approvalRouting = mock(ApprovalRoutingService.class);
        approvalService = mock(ApprovalService.class);
        recommendationService = mock(CourseRecommendationService.class);
        noticeMapper = mock(NoticeMapper.class);
        userMapper = mock(UserMapper.class);
        // 守护路径不触学期配置，直接用真实实例，避免多余 stub
        service = new AiToolService(studentMapper, selectionMapper, selectionService, courseService,
                approvalRouting, approvalService, recommendationService, noticeMapper, userMapper,
                new CurrentSemester("2026-2027-1"));
    }

    @Test
    @DisplayName("T-0.16 直测：requireStudent 非学生账号 → ForbiddenException「该功能仅限学生账号使用」")
    void requireStudent_asNonStudent_throwsForbiddenException() {
        // 教师工号在 student 表查不到 → 角色守护触发
        when(studentMapper.selectOne(any())).thenReturn(null);

        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> service.buildCourseOptionsCard("t001", null));

        assertEquals("该功能仅限学生账号使用", ex.getMessage());
    }

    @Test
    void academicSummaryReconcilesCreditsAgainstTheSameCourseRows() {
        Student student = new Student();
        student.setId(42L);
        when(studentMapper.selectOne(any())).thenReturn(student);
        List<Course> courses = List.of(
                CoursePlannerTest.course(1, "高数", "周一1-2节", 4),
                CoursePlannerTest.course(2, "英语", "周一3-4节", 3),
                CoursePlannerTest.course(3, "数据结构", "周二3-4节", 3),
                CoursePlannerTest.course(4, "离散数学", "周二1-2节", 3),
                CoursePlannerTest.course(5, "旧学期课程", "周三1-2节", 2));
        courses.get(4).setSemester("2025-2026-2");
        List<Selection> selected = List.of(CoursePlannerTest.held(1, 90), CoursePlannerTest.held(2, 85),
                CoursePlannerTest.held(3, 78), CoursePlannerTest.held(4, null), CoursePlannerTest.held(5, 0));
        when(selectionService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(selected);
        when(courseService.listByIds(any())).thenReturn(courses);
        var card = service.academicCard("student", AcademicQuery.parse("我这学期选了几门课？"));
        assertThat(card.get("summary").toString())
                .contains("4 门课、13 学分", "3 门、10 学分", "1 门、3 学分", "÷ 10 ≈ 3.61");
        assertThat((List<?>) card.get("items")).hasSize(4);
        assertThat(service.academicCard("student", AcademicQuery.parse("我的平均绩点是多少"))
                .get("summary").toString()).contains("全部学期", "÷ 12 ≈ 3.01");
        assertThat(service.academicCard("student", AcademicQuery.parse("2025-2026-2的已公布成绩有几门"))
                .get("summary").toString()).contains("1 门课、2 学分", "÷ 2 ≈ 0");
        assertThat(service.academicCard("student", new AcademicQuery("2020-2021-2", false))
                .get("summary").toString()).contains("0 门课", "尚无法计算");
    }

    @Test
    void academicQuestionsKeepPolicyAndOtherPeopleOutOfPersonalQueries() {
        for (String q : List.of("绩点如何计算", "别人的绩点是多少", "退课后我的学分是多少",
                "我上学期的绩点是多少", "我的计算机课有多少学分")) {
            assertThat(AcademicQuery.parse(q)).as(q).isNull();
        }
        for (String q : List.of("这个学期我选了几门课？", "为什么我当前的平均绩点是3.61？",
                "我用于平均绩点计算的一共有多少学分？", "我现在有多少学分",
                "我的平均绩点是怎么计算出来的？", "为什么我选了13学分，算绩点时却只有10学分")) {
            assertThat(AcademicQuery.parse(q)).as(q).isNotNull();
        }
    }
}
