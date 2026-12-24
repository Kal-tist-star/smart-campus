package com.smartcampus.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.config.CurrentSemester;
import com.smartcampus.entity.Student;
import com.smartcampus.mapper.ApprovalRuleMapper;
import com.smartcampus.mapper.ClazzMapper;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.mapper.UserMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * ApprovalRoutingService.buildResolved 角色不足直测（T-0.16 直测，2026-11-17）。
 *
 * <p>不走 Web 层，直接 new ApprovalRoutingService（Mapper 全部 Mockito mock，不连库），
 * 直调 buildResolved。钉死角色守护分支（T-1.9 收口）：<b>登录身份不是学生 →
 * ForbiddenException「仅学生账号可发起教务申请」</b>，且守护在规则匹配/审批链解析之前触发。
 */
class ApprovalRoutingServiceGuardDirectTest {

    private StudentMapper studentMapper;

    private ApprovalRoutingService service;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // buildResolved 按方法引用构造 LambdaQueryWrapper<Student>，手工注册 TableInfo（不触库）
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Student.class);
    }

    @BeforeEach
    void setUp() {
        studentMapper = mock(StudentMapper.class);
        // 其余 Mapper 守护路径不触达，仅满足构造器
        service = new ApprovalRoutingService(mock(ApprovalRuleMapper.class), studentMapper,
                mock(ClazzMapper.class), mock(TeacherMapper.class), mock(UserMapper.class),
                mock(CourseMapper.class), mock(SelectionMapper.class),
                new CurrentSemester("2026-2027-1"));
    }

    @Test
    @DisplayName("T-0.16 直测：buildResolved 非学生账号 → ForbiddenException「仅学生账号可发起教务申请」")
    void buildResolved_asNonStudent_throwsForbiddenException() {
        // 教师工号在 student 表查不到 → 在查规则/解析审批人之前就抛出
        when(studentMapper.selectOne(any())).thenReturn(null);

        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> service.buildResolved("t001", "LEAVE", Map.of(), "家里有事"));

        assertEquals("仅学生账号可发起教务申请", ex.getMessage());
    }
}
