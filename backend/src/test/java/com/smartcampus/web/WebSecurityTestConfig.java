package com.smartcampus.web;

import com.smartcampus.security.JwtUtil;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Web 层切片测试的公共安全链装配（测试基建）。
 *
 * <p>标准用法（每个测试类）：
 * <pre>
 *   &#64;WebMvcTest(controllers = XxxController.class, properties = {
 *       "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
 *       "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
 *   &#64;Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class})
 *   class XxxControllerTest extends SecurityWebTestSupport { ... }
 * </pre>
 * 控制器依赖一律 &#64;MockBean；安全链（SecurityConfig + JwtAuthenticationFilter）与
 * 真实 JwtUtil 由本配置提供，MockMvc 经 MockMvcSecurityConfiguration 自动挂上真实过滤器链。
 *
 * <p>JwtUtil 必须是真 bean：JwtAuthenticationFilter 的验签、AuthController 登出时的 jti 解析
 * 都要求真实签发/验签能力，mock 掉就测不出「接线」问题。
 *
 * <p><b>踩坑记录</b>：不能在 &#64;Bean 方法里用 ReflectionTestUtils 预设 &#64;Value 字段——
 * 容器对 @Bean 返回的实例同样执行 @Value 字段注入，会把预设值覆盖成 application.yml
 * 的生产密钥（这就是最初「有效 token 也 401」的根因）。因此测试密钥一律走
 * &#64;WebMvcTest 的 properties（测试环境优先级最高），由容器注入。
 */
@TestConfiguration(proxyBeanMethods = false)
public class WebSecurityTestConfig {

    /** HS256 要求密钥至少 32 字节；与 application.yml 的生产密钥无关 */
    public static final String TEST_SECRET =
            "web-slice-test-secret-key-0123456789abcdef0123456789abcdef";

    /** 与 application.yml 的 24h TTL 一致 */
    public static final long TEST_EXPIRATION_MS = 86_400_000L;

    @Bean
    public JwtUtil jwtUtil() {
        // secret/expiration 由容器按 @WebMvcTest properties 注入（见类注释的踩坑记录）
        return new JwtUtil();
    }
}
