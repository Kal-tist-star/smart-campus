package com.smartcampus.web;

import com.smartcampus.security.JwtUtil;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Web 层安全测试基类：统一令牌签发与上下文清理。
 *
 * <p>本类自持一个与 {@link WebSecurityTestConfig#jwtUtil()} 同密钥的 JwtUtil
 * 用于签发测试令牌——用真密钥签出来的 token 才能通过过滤器的验签，
 * 伪造签名用例则用另一把密钥签发后再送入。
 *
 * <p>所有子类经 {@link LazyMyBatisMappersInitializer} 中和主类 @MapperScan 的泄漏，
 * 详见该类说明。
 */
@ContextConfiguration(initializers = LazyMyBatisMappersInitializer.class)
public abstract class SecurityWebTestSupport {

    private static final JwtUtil TOKEN_MINTER = createTokenMinter();

    private static JwtUtil createTokenMinter() {
        JwtUtil jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", WebSecurityTestConfig.TEST_SECRET);
        ReflectionTestUtils.setField(jwtUtil, "expiration", WebSecurityTestConfig.TEST_EXPIRATION_MS);
        return jwtUtil;
    }

    /** 用测试密钥签发一个真实可验签的 JWT（过滤器会认它） */
    protected static String mintToken(Long userId, String username, String role) {
        return TOKEN_MINTER.generateToken(userId, username, role);
    }

    /** 直接得到 Authorization 头的值 */
    protected static String bearer(Long userId, String username, String role) {
        return "Bearer " + mintToken(userId, username, role);
    }

    /** 取令牌的 jti：登出/吊销类用例要按它精确 stub 与 verify */
    protected static String jtiOf(String token) {
        return TOKEN_MINTER.parseToken(token).getId();
    }

    /** 取令牌的签发时间（毫秒）：用户级吊销用例需要精确匹配 issuedAt */
    protected static long issuedAtOf(String token) {
        return TOKEN_MINTER.parseToken(token).getIssuedAt().getTime();
    }

    @BeforeEach
    void clearSecurityContextBetweenTests() {
        SecurityContextHolder.clearContext();
    }
}
