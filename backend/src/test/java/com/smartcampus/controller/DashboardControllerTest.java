package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.common.GlobalExceptionHandler;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.entity.AiChatLog;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.AiChatLogMapper;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.NoticeMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.UserMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.JwtUtil;
import com.smartcampus.security.TokenRevokeService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DashboardController Web 层测试：不连库、不加依赖。
 *
 * <p>装配方式同 {@link CourseControllerTest}（@SpringBootTest(MOCK) 最小上下文，
 * 为何不用 @WebMvcTest 见该类说明）；五个 Mapper 一律 @MockBean。
 *
 * <p>语义要点（与 2026-10-30 冒烟实测一致）：/api/dashboard/summary 是 ADMIN 专属
 * （@PreAuthorize("hasRole('ADMIN')")），学生/教师访问 → HTTP 403 + code=403；
 * 未认证/无效 token → HTTP 401 + code=401。
 */
@SpringBootTest(classes = DashboardControllerTest.WebTestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class DashboardControllerTest {

    /** 最小 Web 测试上下文：无 @MapperScan、无数据源、无 Redis。 */
    @Configuration
    @EnableWebMvc
    @Import({DashboardController.class,
            GlobalExceptionHandler.class,
            SecurityConfig.class, com.smartcampus.security.AiRateLimitFilter.class,
            JwtAuthenticationFilter.class,
            JwtUtil.class,
            TokenRevokeService.class})
    static class WebTestApp {
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtUtil jwtUtil;

    @MockBean
    private UserMapper userMapper;

    @MockBean
    private CourseMapper courseMapper;

    @MockBean
    private SelectionMapper selectionMapper;

    @MockBean
    private NoticeMapper noticeMapper;

    @MockBean
    private TeacherMapper teacherMapper;

    @MockBean
    private AiChatLogMapper aiChatLogMapper;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // summary() 用的是字符串列名的 QueryWrapper，不解析 lambda；
        // 这里仅注册实体元数据以保持与真实启动行为一致（不触库）。
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, User.class);
        TableInfoHelper.initTableInfo(assistant, AiChatLog.class);
    }

    private String token(String username, String role) {
        return jwtUtil.generateToken(1L, username, role);
    }

    private void stubSummaryCounts() {
        when(userMapper.selectCount(any())).thenReturn(3L);
        when(courseMapper.selectCount(any())).thenReturn(5L);
        when(selectionMapper.selectCount(any())).thenReturn(10L);
        when(noticeMapper.selectCount(any())).thenReturn(2L);
        when(userMapper.selectMaps(any()))
                .thenReturn(List.of(Map.of("role", "ADMIN", "cnt", 1L)));
        when(selectionMapper.selectMaps(any())).thenReturn(List.of());
        when(courseMapper.selectList(any())).thenReturn(List.of());
        when(aiChatLogMapper.selectMaps(any())).thenReturn(List.of());
    }

    // ---------- 正常路 ----------

    @Test
    @DisplayName("管理员 GET /api/dashboard/summary → 200, code=200，含平台规模数据")
    void summary_asAdmin_returns200() throws Exception {
        stubSummaryCounts();
        mockMvc.perform(get("/api/dashboard/summary")
                        .header("Authorization", "Bearer " + token("admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.userCount").value(3))
                .andExpect(jsonPath("$.data.courseCount").value(5))
                .andExpect(jsonPath("$.data.selectionCount").value(10))
                .andExpect(jsonPath("$.data.noticeCount").value(2))
                .andExpect(jsonPath("$.data.roleCounts.ADMIN").value(1));
    }

    // ---------- 未认证：401 ----------

    @Test
    @DisplayName("未带 token GET /api/dashboard/summary → 401, code=401")
    void summary_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/dashboard/summary"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));
    }

    @Test
    @DisplayName("无效 token GET /api/dashboard/summary → 401, code=401")
    void summary_withInvalidToken_returns401() throws Exception {
        mockMvc.perform(get("/api/dashboard/summary")
                        .header("Authorization", "Bearer garbage.token.value"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    // ---------- 越权：学生/教师访问 ADMIN 专属端点 → 403（与 2026-10-30 冒烟实测一致） ----------

    @Test
    @DisplayName("学生 GET /api/dashboard/summary → 403, code=403")
    void summary_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/dashboard/summary")
                        .header("Authorization", "Bearer " + token("s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }

    @Test
    @DisplayName("教师 GET /api/dashboard/summary → 403, code=403")
    void summary_asTeacher_returns403() throws Exception {
        mockMvc.perform(get("/api/dashboard/summary")
                        .header("Authorization", "Bearer " + token("t001", "TEACHER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }
}
