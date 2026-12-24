package com.smartcampus.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.dto.ApprovalSubmitRequest;
import com.smartcampus.entity.ApprovalRequest;
import com.smartcampus.entity.ApprovalStep;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.ApprovalRequestMapper;
import com.smartcampus.mapper.ApprovalStepMapper;
import com.smartcampus.mapper.LeaveRecordMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.UserMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * ApprovalService 断权方法直测（T-0.16 直测，2026-11-17）。
 *
 * <p>与 {@link com.smartcampus.controller.ApprovalOwnershipGuardTest}（Web 层）的区别：
 * 那里经 MockMvc + GlobalExceptionHandler 断言 HTTP 映射（403），异常的真实类型在
 * 异常处理器处被「翻译」过，无法钉住 Service 直接抛出的类型。本类绕过 MVC，
 * 直接 new ApprovalService（依赖全部 Mockito mock，不连库）直调方法，钉死两件事：
 * <b>异常类型</b>（必须是 ForbiddenException，不是裸 RuntimeException）与<b>关键消息</b>。
 *
 * <p>assertCurrentApprover 为私有方法，经唯一入口 approve/reject 直调触发
 * （requireRequest → currentStep 之后立即命中守护，无需 stub 其他依赖）。
 */
class ApprovalServiceDirectTest {

    private ApprovalRequestMapper requestMapper;
    private ApprovalStepMapper stepMapper;
    private StudentMapper studentMapper;
    private UserMapper userMapper;
    private LeaveRecordMapper leaveRecordMapper;
    private ApprovalRoutingService routing;
    private ApprovalOutbox outbox;
    private ApprovalSnapshotService snapshotService;

    private ApprovalService service;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // 被测路径按方法引用构造 LambdaQueryWrapper，MP 3.5.5 解析列名依赖 TableInfo 缓存；
        // 纯单测环境无 MP 启动流程，手工注册（不触库）。
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Student.class);
        TableInfoHelper.initTableInfo(assistant, User.class);
        TableInfoHelper.initTableInfo(assistant, ApprovalStep.class);
    }

    @BeforeEach
    void setUp() {
        requestMapper = mock(ApprovalRequestMapper.class);
        stepMapper = mock(ApprovalStepMapper.class);
        studentMapper = mock(StudentMapper.class);
        userMapper = mock(UserMapper.class);
        leaveRecordMapper = mock(LeaveRecordMapper.class);
        routing = mock(ApprovalRoutingService.class);
        outbox = mock(ApprovalOutbox.class);
        snapshotService = mock(ApprovalSnapshotService.class);
        // 越权路径在 handler 执行前就抛出，handlers 传空列表即可
        service = new ApprovalService(requestMapper, stepMapper, studentMapper, userMapper,
                leaveRecordMapper, routing, outbox, snapshotService, List.of(), mock(ApprovalConfirmation.class));
    }

    @Test
    @DisplayName("T-0.16 直测：submit 非学生账号 → ForbiddenException「仅学生账号可发起教务申请」")
    void submit_asNonStudent_throwsForbiddenException() {
        // 教师工号在 student 表查不到 → 守护在生成申请单之前触发
        when(studentMapper.selectOne(any())).thenReturn(null);

        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> service.submit("t001", new ApprovalSubmitRequest()));

        assertEquals("仅学生账号可发起教务申请", ex.getMessage());
    }

    @Test
    @DisplayName("T-0.16 直测：cancel 撤回他人申请 → ForbiddenException「无权撤回他人的申请」")
    void cancel_otherStudentRequest_throwsForbiddenException() {
        when(userMapper.selectOne(any())).thenReturn(user(1L, "s001", "STUDENT"));
        // 申请 studentId=999，登录学生 s001(id=1) 不是本人 → 403
        when(requestMapper.selectById(5L)).thenReturn(request(5L, 999L, "PENDING"));
        when(studentMapper.selectOne(any())).thenReturn(student(1L, "s001"));

        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> service.cancel(5L, "s001"));

        assertEquals("无权撤回他人的申请", ex.getMessage());
    }

    @Test
    @DisplayName("T-0.16 直测：detail 非本人/非审批人/非 ADMIN → ForbiddenException「无权查看该申请」")
    void detail_asOutsider_throwsForbiddenException() {
        when(userMapper.selectOne(any())).thenReturn(user(9L, "t001", "TEACHER"));
        when(requestMapper.selectById(5L)).thenReturn(request(5L, 999L, "PENDING"));
        when(studentMapper.selectOne(any())).thenReturn(null); // 教师不是学生 → owner=false
        when(stepMapper.selectCount(any())).thenReturn(0L);    // 从未审批过 → approver=false

        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> service.detail(5L, "t001"));

        assertEquals("无权查看该申请", ex.getMessage());
    }

    @Test
    @DisplayName("T-0.16 直测：approve 非当前审批人（管理员不豁免）→ ForbiddenException「无权审批该申请」")
    void approve_asNonCurrentApprover_throwsForbiddenException() {
        when(userMapper.selectOne(any())).thenReturn(user(100L, "admin", "ADMIN"));
        ApprovalRequest pending = request(5L, 999L, "PENDING");
        pending.setCurrentStep(1);
        when(requestMapper.selectById(5L)).thenReturn(pending);
        // 当前步骤审批人是 77 号教师，admin(100) 不是 → assertCurrentApprover 命中
        when(stepMapper.selectOne(any())).thenReturn(step(5L, 1, 77L));

        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> service.approve(5L, "admin", "管理员代批"));

        assertEquals("无权审批该申请", ex.getMessage());
    }

    // ---------- fixtures ----------

    private static User user(Long id, String username, String role) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        u.setRole(role);
        u.setStatus(1);
        return u;
    }

    private static Student student(Long id, String studentNo) {
        Student s = new Student();
        s.setId(id);
        s.setStudentNo(studentNo);
        return s;
    }

    private static ApprovalRequest request(Long id, Long studentId, String status) {
        ApprovalRequest r = new ApprovalRequest();
        r.setId(id);
        r.setStudentId(studentId);
        r.setStatus(status);
        return r;
    }

    private static ApprovalStep step(Long requestId, int stepNo, Long approverId) {
        ApprovalStep s = new ApprovalStep();
        s.setRequestId(requestId);
        s.setStepNo(stepNo);
        s.setStatus("PENDING");
        s.setApproverId(approverId);
        return s;
    }
}
