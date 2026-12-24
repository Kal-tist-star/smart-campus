package com.smartcampus.web;

import com.smartcampus.config.SecurityConfig;
import com.smartcampus.common.AuthenticationFailedException;
import com.smartcampus.controller.AuthController;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.AuthService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AuthController 的 Web 层测试（真实安全链 + MockMvc，不连库）。
 *
 * <p>钉死的语义（2026-10-30 T-1.6/T-1.7 修透后的现状）：
 * <ul>
 *   <li>登录成功 → HTTP 200 + body{code:200, data:token}；</li>
 *   <li>登录失败（AuthenticationFailedException）→ HTTP 401 + body{code:401}；</li>
 *   <li>登出（有效令牌）→ HTTP 200 + body{code:200}，且该令牌 jti 按剩余有效期被吊销；</li>
 *   <li>未带/坏令牌访问登出 → HTTP 401（URL 受 anyRequest().authenticated() 保护，
 *       控制器里「header 缺失/令牌无效也返回成功」的幂等分支实际不可达——语义偏差清单 D2）。</li>
 * </ul>
 */
// MapperFactoryBean 泄漏由基类上的 LazyMyBatisMappersInitializer 中和（测试全程不触库）；
// jwt.* 走测试 properties，否则 @Value 会注回 application.yml 的生产密钥（见 WebSecurityTestConfig 踩坑记录）
@WebMvcTest(controllers = AuthController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class})
class AuthControllerTest extends SecurityWebTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private AuthService authService;

    @MockBean
    private TokenRevokeService tokenRevokeService;

    @Test
    void loginSuccess_http200_bodyCarriesToken() throws Exception {
        when(authService.login("alice", "pw@123456")).thenReturn("jwt-token-abc");

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"alice\",\"password\":\"pw@123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message").value("success"))
                .andExpect(jsonPath("$.data").value("jwt-token-abc"));

        verify(authService).login("alice", "pw@123456");
    }

    @Test
    void loginWrongPassword_http401_bodyCode401() throws Exception {
        when(authService.login("alice", "bad-pw"))
                .thenThrow(new AuthenticationFailedException("用户名或密码错误"));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"alice\",\"password\":\"bad-pw\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("用户名或密码错误"))
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    @Test
    void loginDisabledAccount_http401_bodyCode401() throws Exception {
        when(authService.login("bob", "pw@123456"))
                .thenThrow(new AuthenticationFailedException("账号已被禁用"));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bob\",\"password\":\"pw@123456\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("账号已被禁用"));
    }

    @Test
    void loginBlankUsername_rejectedByValidation_http400() throws Exception {
        // 语义偏差 D3：@Valid 失败无专属 handler，返回 Boot 默认 400 错误体（无 Result 包装、无 code 字段）
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"\",\"password\":\"pw@123456\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").doesNotExist());

        verify(authService, never()).login(anyString(), anyString());
    }

    @Test
    void logoutWithValidToken_http200_andRevokesJti() throws Exception {
        String token = mintToken(7L, "alice", "TEACHER");

        mockMvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").value(nullValue()));

        ArgumentCaptor<Long> ttlCaptor = ArgumentCaptor.forClass(Long.class);
        verify(tokenRevokeService).revokeToken(eq(jtiOf(token)), ttlCaptor.capture());
        long ttl = ttlCaptor.getValue();
        Assertions.assertTrue(ttl > 0 && ttl <= WebSecurityTestConfig.TEST_EXPIRATION_MS,
                "吊销 TTL 应为令牌剩余有效期, 实际=" + ttl);
    }

    @Test
    void logoutWithoutHeader_http401_urlProtected() throws Exception {
        // 语义偏差 D2：controller 的 header required=false 分支实际不可达——URL 层先拦 401
        mockMvc.perform(post("/api/auth/logout"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        verify(tokenRevokeService, never()).revokeToken(any(), anyLong());
    }

    @Test
    void logoutWithGarbageToken_http401_neverRevokes() throws Exception {
        // 语义偏差 D2：「令牌无效也返回成功」的幂等语义在过滤器层就被 401 拦下，实际不可达
        mockMvc.perform(post("/api/auth/logout").header("Authorization", "Bearer garbage-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        verify(tokenRevokeService, never()).revokeToken(any(), anyLong());
    }
}
