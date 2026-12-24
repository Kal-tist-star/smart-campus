package com.smartcampus.security;

import java.time.Duration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * TokenRevokeService 的内存降级路径测试（T-1.6）。
 * Redis 不可用时（ObjectProvider 拿不到 bean）走 ConcurrentHashMap 兜底，单机场景必须仍然生效。
 *
 * <p>T-0.14 增补第二种降级形态：Redis bean 存在但读写操作抛 RuntimeException——
 * 与上面「拿不到 bean」不同，这条路径真实调用 Redis 后失败，异常同样不得外泄，
 * 且内存兜底必须已经先写入并生效。
 */
class TokenRevokeServiceTest {

    private TokenRevokeService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        service = new TokenRevokeService(provider);
    }

    @Test
    void revokeToken_makesThatTokenRevokedWhileTtlLasts() {
        service.revokeToken("jti-1", 60_000L);

        assertTrue(service.isTokenRevoked("jti-1"));
        assertFalse(service.isTokenRevoked("jti-other"));
        assertTrue(service.cachedTokenCount() >= 1);
    }

    @Test
    void revokeToken_withZeroTtl_doesNotRevokeForever() {
        // ttl=0 表示令牌本身已到期，吊销条目应立即失效，不能无限占用内存
        service.revokeToken("jti-expired", 0L);

        assertFalse(service.isTokenRevoked("jti-expired"));
    }

    @Test
    void revokeToken_nullOrEmptyJti_isNoOp() {
        service.revokeToken(null, 60_000L);
        service.revokeToken("", 60_000L);

        assertFalse(service.isTokenRevoked(null));
        assertFalse(service.isTokenRevoked(""));
    }

    @Test
    void revokeUserBefore_invalidatesTokensIssuedEarlierStrictly() {
        service.revokeUserBefore(7L, 1_000_000L);

        assertTrue(service.isIssuedBeforeRevoke(7L, 999_999L), "早于吊销时间点签发的令牌应失效");
        assertFalse(service.isIssuedBeforeRevoke(7L, 1_000_000L), "同一毫秒签发的令牌不判失效（边界取严）");
        assertFalse(service.isIssuedBeforeRevoke(7L, 1_000_001L), "之后签发的令牌（重新登录）应有效");
        assertFalse(service.isIssuedBeforeRevoke(8L, 1L), "只影响指定用户");
    }

    @Test
    void nullUserId_isTreatedAsNotRevoked() {
        service.revokeUserBefore(null, 1L);

        assertFalse(service.isIssuedBeforeRevoke(null, 0L));
    }

    /** 与 setUp 的「拿不到 Redis」形态区分：这里模拟 Redis bean 存在、但操作时抛异常的形态 */
    @SuppressWarnings("unchecked")
    private static TokenRevokeService serviceWithRedis(StringRedisTemplate redis) {
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redis);
        return new TokenRevokeService(provider);
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisWriteFailure_degradesToMemoryFallbackWithoutLeaking() {
        // 写路径降级（T-0.14）：Redis 存在但写操作抛 RuntimeException——
        // revokeToken/revokeUserBefore 不得外泄异常，且内存兜底已先写入并生效
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        RuntimeException redisDown = new RuntimeException("redis write down");
        when(redis.opsForValue()).thenReturn(ops);
        doThrow(redisDown).when(ops).set(eq("jwt:revoked:jti:jti-redis-down"), eq("1"), any(Duration.class));
        doThrow(redisDown).when(ops).set("jwt:revoked:user:42", "5000000");
        TokenRevokeService degraded = serviceWithRedis(redis);

        assertDoesNotThrow(() -> degraded.revokeToken("jti-redis-down", 60_000L),
                "Redis 写失败必须被降级捕获，不得外泄到调用方");
        assertDoesNotThrow(() -> degraded.revokeUserBefore(42L, 5_000_000L),
                "Redis 写失败必须被降级捕获，不得外泄到调用方");

        // mock 贴近真实调用路径的证据：两条 Redis 写确实被发起过（之后才被降级捕获）
        verify(ops).set(eq("jwt:revoked:jti:jti-redis-down"), eq("1"), any(Duration.class));
        verify(ops).set("jwt:revoked:user:42", "5000000");

        // 兜底生效的证据：紧接的本机（内存）再查返回已吊销，与 Redis 无关
        assertTrue(degraded.isTokenRevoked("jti-redis-down"), "Redis 写失败后内存兜底必须让 jti 吊销仍生效");
        assertTrue(degraded.isIssuedBeforeRevoke(42L, 4_999_999L), "Redis 写失败后内存兜底必须让用户级吊销仍生效");
        assertFalse(degraded.isIssuedBeforeRevoke(42L, 5_000_000L), "同毫秒边界取严的语义在降级路径下保持一致");
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisReadFailure_degradesToMemoryStateWithoutLeaking() {
        // 读路径降级（T-0.14）：Redis 存在但读操作抛 RuntimeException——
        // isTokenRevoked 不得外泄异常，结论按内存态给出（未命中→false；已命中→true）
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        RuntimeException redisDown = new RuntimeException("redis read down");
        when(redis.opsForValue()).thenReturn(ops);
        when(redis.hasKey("jwt:revoked:jti:never-revoked")).thenThrow(redisDown);
        when(ops.get("jwt:revoked:user:99")).thenThrow(redisDown);
        TokenRevokeService degraded = serviceWithRedis(redis);

        assertDoesNotThrow(() -> assertFalse(degraded.isTokenRevoked("never-revoked"),
                "内存未命中且 Redis 读失败时按内存态返回未吊销"));
        verify(redis).hasKey("jwt:revoked:jti:never-revoked");

        // 内存已有吊销记录时：本机结论不被 Redis 读失败翻转，也不再依赖 Redis
        degraded.revokeToken("jti-read-down", 60_000L);
        assertTrue(degraded.isTokenRevoked("jti-read-down"), "内存已吊销的 jti 不因 Redis 读失败而翻转结论");
        verify(redis, never()).hasKey("jwt:revoked:jti:jti-read-down");

        // 用户级读路径同样降级：内存无记录 + Redis 读失败 → 按未吊销处理
        assertFalse(degraded.isIssuedBeforeRevoke(99L, 1L), "Redis 读失败按未吊销处理，不外泄异常");
        verify(ops).get("jwt:revoked:user:99");
    }
}
