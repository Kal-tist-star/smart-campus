package com.smartcampus.web;

import com.smartcampus.config.SecurityConfig;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.JwtUtil;
import com.smartcampus.security.TokenRevokeService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * JwtAuthenticationFilter 的 Web 层接线测试（T-1.6 吊销链路的守护网）。
 *
 * <p>独立补审的结论：过滤器的两级吊销检查（jti 登出吊销 + userId 签发时间吊销）此前零测试，
 * 把这两段注释掉本套件其余 56 例照样全绿。本类让「真实请求穿过真实安全链」，
 * 以 SecurityProbeController 的响应 + 401 入口点为观测点：
 * <ul>
 *   <li>有效未吊销 token → 过滤器赋权 → 探针 200 并回吐身份；</li>
 *   <li>已吊销（任一级）→ 不赋权 → anyRequest().authenticated() → 401；</li>
 *   <li>并用 verify(tokenRevokeService) 证明过滤器确实先查吊销再赋权。</li>
 * </ul>
 * 守护力已实证：注释掉两级吊销检查后 revokedJti / userLevelRevoked / validToken 三例必红。
 * T-0.14 增补：下游异常传播守护——把 filterChain.doFilter 移回 try 内后
 * downstreamException_propagates_andDoFilterExactlyOnce 必红。
 */
// MapperFactoryBean 泄漏由基类上的 LazyMyBatisMappersInitializer 中和（测试全程不触库）；
// jwt.* 走测试 properties，否则 @Value 会注回 application.yml 的生产密钥（见 WebSecurityTestConfig 踩坑记录）
@WebMvcTest(controllers = SecurityProbeController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class})
class JwtAuthenticationFilterTest extends SecurityWebTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private TokenRevokeService tokenRevokeService;

    private static final Long USER_ID = 7L;
    private static final String USERNAME = "alice";
    private static final String ROLE = "TEACHER";

    @Test
    void validNonRevokedToken_authenticationReachesDownstream() throws Exception {
        String token = mintToken(USER_ID, USERNAME, ROLE);
        long issuedAt = issuedAtOf(token);

        mockMvc.perform(get("/api/test/whoami").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(USERNAME))
                .andExpect(jsonPath("$.authorities").value(hasItem("ROLE_" + ROLE)));

        // 接线证明：赋权前两级吊销检查都必须被咨询（一级 jti + 二级 userId+签发时间）
        verify(tokenRevokeService).isTokenRevoked(jtiOf(token));
        verify(tokenRevokeService).isIssuedBeforeRevoke(USER_ID, issuedAt);
    }

    @Test
    void revokedJtiToken_notAuthenticated() throws Exception {
        String token = mintToken(USER_ID, USERNAME, ROLE);
        // 登出后 jti 进入黑名单：签名与有效期都合法，也必须被拒
        when(tokenRevokeService.isTokenRevoked(jtiOf(token))).thenReturn(true);

        mockMvc.perform(get("/api/test/whoami").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));
    }

    @Test
    void userLevelRevokedToken_notAuthenticated() throws Exception {
        String token = mintToken(USER_ID, USERNAME, ROLE);
        // 禁用账号/改密后的用户级吊销：令牌签发早于吊销时刻 → 一律失效
        when(tokenRevokeService.isIssuedBeforeRevoke(USER_ID, issuedAtOf(token))).thenReturn(true);

        mockMvc.perform(get("/api/test/whoami").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));
    }

    @Test
    void forgedSignatureToken_notAuthenticated() throws Exception {
        // 用另一把密钥签发：对本服务而言就是伪造签名
        JwtUtil forger = new JwtUtil();
        ReflectionTestUtils.setField(forger, "secret", "forged-by-attacker-key-0123456789abcdef0123456789");
        ReflectionTestUtils.setField(forger, "expiration", WebSecurityTestConfig.TEST_EXPIRATION_MS);
        String forged = forger.generateToken(USER_ID, USERNAME, "ADMIN");

        mockMvc.perform(get("/api/test/whoami").header("Authorization", "Bearer " + forged))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));

        // 验签失败发生在吊销检查之前：吊销服务根本不该被碰
        verifyNoInteractions(tokenRevokeService);
    }

    @Test
    void missingToken_anonymousPassesToUrlLayer() throws Exception {
        // 无 token 时过滤器必须匿名放行，由 URL 层(anyRequest().authenticated())决定 401
        mockMvc.perform(get("/api/test/whoami"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));

        verifyNoInteractions(tokenRevokeService);
    }

    @Test
    void garbageToken_notAuthenticated() throws Exception {
        mockMvc.perform(get("/api/test/whoami").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));

        verifyNoInteractions(tokenRevokeService);
    }

    @Test
    void downstreamException_propagates_andDoFilterExactlyOnce() throws Exception {
        // T-0.14：filterChain.doFilter 在令牌解析的 try 之外调用——下游（后续过滤器/控制器）
        // 抛出的 ServletException 必须原样向上传播，不能被过滤器的 catch 吞掉，也不允许二次 doFilter。
        // 用 MockMvc 无法 verify 底层 FilterChain 的调用次数，这里直接以真实过滤器 + 真实 JwtUtil
        // 走完整吊销检查路径，仅把下游 FilterChain 换成抛异常的 mock（最贴近该逻辑的真实调用形态）。
        JwtUtil realJwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(realJwtUtil, "secret", WebSecurityTestConfig.TEST_SECRET);
        ReflectionTestUtils.setField(realJwtUtil, "expiration", WebSecurityTestConfig.TEST_EXPIRATION_MS);
        TokenRevokeService revoker = mock(TokenRevokeService.class);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(realJwtUtil, revoker);

        String token = mintToken(USER_ID, USERNAME, ROLE);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        FilterChain chain = mock(FilterChain.class);
        ServletException downstream = new ServletException("downstream exploded");
        doThrow(downstream).when(chain).doFilter(request, response);

        ServletException propagated = assertThrows(ServletException.class,
                () -> filter.doFilter(request, response, chain),
                "下游异常必须向上传播，不得被过滤器吞掉");

        // 原样传播：冒出来的就是下游抛出的那一个异常实例，没有被吞也没有被包装
        assertSame(downstream, propagated);
        // 恰好一次：既不是被吞（0 次），也不是异常后重试/补发（>1 次）
        verify(chain, times(1)).doFilter(request, response);
        // 异常发生在过滤器正常工作完成之后：赋权前的两级吊销检查已按真实路径走完
        verify(revoker).isTokenRevoked(jtiOf(token));
    }
}
