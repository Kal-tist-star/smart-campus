package com.smartcampus.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.entity.OperationLog;
import com.smartcampus.mapper.OperationLogMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.web.SecurityWebTestSupport;
import com.smartcampus.web.WebSecurityTestConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * OperationLogController 的 Web 层测试（真实安全链 + MockMvc，不连库）。
 *
 * <p>钉死的语义（以 2026-11-01 代码实测为准，对应 T-0.12 语义表 2.14）：
 * <ul>
 *   <li>类级 @PreAuthorize("hasRole('ADMIN')") 对唯一端点 /page 生效：
 *       管理员 200/200，学生/教师 403/403；</li>
 *   <li>只读端点：仅 GET /page，无写路径，无额外业务错误分支；</li>
 *   <li>未认证/无效 token → HTTP 401 + code=401。</li>
 * </ul>
 */
@WebMvcTest(controllers = OperationLogController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class})
class OperationLogControllerTest extends SecurityWebTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private OperationLogMapper operationLogMapper;

    @MockBean
    private TokenRevokeService tokenRevokeService;

    // ---------- 正常路：管理员视角 ----------

    @Test
    @DisplayName("管理员 GET /api/log/page → 200, code=200（类级 @PreAuthorize 仅 ADMIN）")
    void page_asAdmin_returns200() throws Exception {
        Page<OperationLog> page = new Page<>(1, 10);
        page.setRecords(List.of(log(1L, "admin", "登录")));
        page.setTotal(1);
        when(operationLogMapper.selectPage(any(), any())).thenReturn(page);

        mockMvc.perform(get("/api/log/page").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].operation").value("登录"));
    }

    // ---------- 越权：非管理员一律 403（类级 @PreAuthorize） ----------

    @Test
    @DisplayName("学生 GET /api/log/page → 403, code=403")
    void page_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/log/page").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }

    @Test
    @DisplayName("教师 GET /api/log/page → 403, code=403")
    void page_asTeacher_returns403() throws Exception {
        mockMvc.perform(get("/api/log/page").header("Authorization", bearer(9L, "t001", "TEACHER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    // ---------- 未认证：401 ----------

    @Test
    @DisplayName("未带 token GET /api/log/page → 401, code=401")
    void page_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/log/page"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));
    }

    @Test
    @DisplayName("无效 token GET /api/log/page → 401, code=401")
    void page_invalidToken_returns401() throws Exception {
        mockMvc.perform(get("/api/log/page").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    // ---------- fixtures ----------

    private static OperationLog log(Long id, String username, String operation) {
        OperationLog l = new OperationLog();
        l.setId(id);
        l.setUserId(100L);
        l.setUsername(username);
        l.setOperation(operation);
        return l;
    }
}
