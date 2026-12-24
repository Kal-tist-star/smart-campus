package com.smartcampus.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.security.SignatureException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JwtUtil 纯单元测试:secret/expiration 通过 @Value 字段注入,
 * 这里用 ReflectionTestUtils 直接写入字段(与 application.yml 的 24h TTL 一致)。
 */
class JwtUtilTest {

    // HS256 要求密钥至少 32 字节(256 位)
    private static final String SECRET = "unit-test-secret-key-0123456789abcdef0123456789abcdef";
    private static final long EXPIRATION_MS = 86_400_000L;

    private JwtUtil jwtUtil;

    @BeforeEach
    void setUp() {
        jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", SECRET);
        ReflectionTestUtils.setField(jwtUtil, "expiration", EXPIRATION_MS);
    }

    @Test
    void generateToken_thenParse_roundTripsSubjectRoleAndUserId() {
        String token = jwtUtil.generateToken(7L, "alice", "TEACHER");

        Claims claims = jwtUtil.parseToken(token);

        assertEquals("alice", claims.getSubject());
        assertEquals("TEACHER", claims.get("role", String.class));
        Number userId = (Number) claims.get("userId");
        assertEquals(7L, userId.longValue());
    }

    @Test
    void generateToken_setsExpirationToConfiguredTtl() {
        String token = jwtUtil.generateToken(7L, "alice", "TEACHER");

        Claims claims = jwtUtil.parseToken(token);

        long ttl = claims.getExpiration().getTime() - claims.getIssuedAt().getTime();
        assertTrue(Math.abs(ttl - EXPIRATION_MS) <= 1000, "TTL 应约等于 24h, 实际=" + ttl);
    }

    @Test
    void parseToken_tamperedSignature_rejected() {
        String token = jwtUtil.generateToken(7L, "alice", "TEACHER");
        // 篡改签名段最后一个字符('A'/'B' 均为合法 base64url 字符,保证解码成功但字节不同)
        char last = token.charAt(token.length() - 1);
        char flipped = last == 'A' ? 'B' : 'A';
        String tampered = token.substring(0, token.length() - 1) + flipped;

        assertThrows(SignatureException.class, () -> jwtUtil.parseToken(tampered));
    }

    @Test
    void parseToken_signedWithDifferentSecret_rejected() {
        JwtUtil other = new JwtUtil();
        ReflectionTestUtils.setField(other, "secret", SECRET + "-rotated");
        ReflectionTestUtils.setField(other, "expiration", EXPIRATION_MS);
        String token = other.generateToken(7L, "alice", "TEACHER");

        assertThrows(SignatureException.class, () -> jwtUtil.parseToken(token));
    }

    @Test
    void parseToken_expiredToken_rejected() {
        // expiration 取负值,签发即已过期,避免依赖 sleep 的时序抖动
        JwtUtil expired = new JwtUtil();
        ReflectionTestUtils.setField(expired, "secret", SECRET);
        ReflectionTestUtils.setField(expired, "expiration", -60_000L);
        String token = expired.generateToken(7L, "alice", "TEACHER");

        assertThrows(ExpiredJwtException.class, () -> jwtUtil.parseToken(token));
    }

    @Test
    void generateToken_carriesUniqueJti_forLaterRevocation() {
        // T-1.6: 登出吊销依赖 jti,必须存在且每条不同
        String first = jwtUtil.parseToken(jwtUtil.generateToken(7L, "alice", "TEACHER")).getId();
        String second = jwtUtil.parseToken(jwtUtil.generateToken(7L, "alice", "TEACHER")).getId();

        assertTrue(first != null && !first.isBlank(), "jti 不能为空");
        assertTrue(!first.equals(second), "同一用户两次登录的 jti 必须不同,实际均为 " + first);
    }

    @Test
    void parseToken_structurallyBrokenToken_rejected() {
        String token = jwtUtil.generateToken(7L, "alice", "TEACHER");
        String truncated = token.substring(0, token.lastIndexOf('.') + 1);

        assertThrows(JwtException.class, () -> jwtUtil.parseToken(truncated));
    }
}
