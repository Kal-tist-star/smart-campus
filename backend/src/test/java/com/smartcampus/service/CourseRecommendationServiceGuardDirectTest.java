package com.smartcampus.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.config.CurrentSemester;
import com.smartcampus.entity.Student;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.StudentMapper;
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
 * CourseRecommendationService.recommend 角色不足直测（T-0.16 直测，2026-11-17）。
 *
 * <p>不走 Web 层，直接 new CourseRecommendationService（Mapper 全部 Mockito mock，不连库），
 * 直调 recommend。钉死角色守护分支（T-1.9 收口）：<b>登录身份不是学生 →
 * ForbiddenException「仅学生账号可使用选课推荐」</b>，不是裸 RuntimeException。
 */
class CourseRecommendationServiceGuardDirectTest {

    private StudentMapper studentMapper;

    private CourseRecommendationService service;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // recommend 按方法引用构造 LambdaQueryWrapper<Student>，手工注册 TableInfo（不触库）
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Student.class);
    }

    @BeforeEach
    void setUp() {
        studentMapper = mock(StudentMapper.class);
        service = new CourseRecommendationService(studentMapper, mock(SelectionMapper.class),
                mock(CourseMapper.class), mock(com.smartcampus.mapper.TeacherMapper.class), new CurrentSemester("2026-2027-1"));
    }

    @Test
    @DisplayName("T-0.16 直测：recommend 非学生账号 → ForbiddenException「仅学生账号可使用选课推荐」")
    void recommend_asNonStudent_throwsForbiddenException() {
        // 教师工号在 student 表查不到 → 在候选课程筛选之前就抛出
        when(studentMapper.selectOne(any())).thenReturn(null);

        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> service.recommend("t001", "周三", null, null, null));

        assertEquals("仅学生账号可使用选课推荐", ex.getMessage());
    }
}
