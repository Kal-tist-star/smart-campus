package com.smartcampus.security;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 令牌吊销服务（T-1.6 的关闭条件之一：登出后令牌立即失效）。
 *
 * <p>两级吊销：
 * <ul>
 *   <li>令牌级（jti）——登出时吊销这一个令牌；</li>
 *   <li>用户级（userId + 签发时间）——禁用账号/改密时让该用户此前签发的令牌全部失效。</li>
 * </ul>
 *
 * <p>存储优先 Redis（多实例、进程重启后仍生效），Redis 不可用时降级到进程内存
 * （单机演示够用，重启后失效）。降级只在「拿不到 Redis」时发生，不向外抛错，
 * 免得 Redis 没起就把整个登录链路带崩——这是有意的可用性优先。
 */
@Service
public class TokenRevokeService {

    private static final String TOKEN_KEY = "jwt:revoked:jti:";
    private static final String USER_KEY = "jwt:revoked:user:";

    /** 内存兜底表的惰性清理阈值，避免无 Redis 时长期运行无限增长 */
    private static final int SWEEP_THRESHOLD = 4096;

    private final StringRedisTemplate redis;

    private final Map<String, Long> revokedJti = new ConcurrentHashMap<>();
    private final Map<Long, Long> revokedUserBefore = new ConcurrentHashMap<>();

    public TokenRevokeService(ObjectProvider<StringRedisTemplate> redisProvider) {
        this.redis = redisProvider.getIfAvailable();
    }

    /**
     * 吊销单个令牌。ttlMillis 传该令牌的剩余有效期即可，令牌自然过期后条目再无用处。
     */
    public void revokeToken(String jti, long ttlMillis) {
        if (jti == null || jti.isEmpty()) {
            return;
        }
        long safeTtl = Math.max(ttlMillis, 0L);
        revokedJti.put(jti, System.currentTimeMillis() + safeTtl);
        if (redis != null) {
            try {
                redis.opsForValue().set(TOKEN_KEY + jti, "1", Duration.ofMillis(Math.max(safeTtl, 1000L)));
            } catch (RuntimeException ignored) {
                // Redis 不可用：内存兜底已写入，单机场景仍然生效
            }
        }
        sweepIfNeeded();
    }

    /**
     * 该令牌是否已被吊销。
     */
    public boolean isTokenRevoked(String jti) {
        if (jti == null || jti.isEmpty()) {
            return false;
        }
        long now = System.currentTimeMillis();
        Long expireAt = revokedJti.get(jti);
        if (expireAt != null) {
            if (expireAt > now) {
                return true;
            }
            revokedJti.remove(jti);
        }
        if (redis != null) {
            try {
                return Boolean.TRUE.equals(redis.hasKey(TOKEN_KEY + jti));
            } catch (RuntimeException ignored) {
                // Redis 读失败：退回内存结论（此处为未命中），可用性优先
            }
        }
        return false;
    }

    /**
     * 让该用户此刻之前签发的令牌全部失效（禁用账号、改密、强制下线时调用）。
     */
    public void revokeUserBefore(Long userId, long epochMillis) {
        if (userId == null) {
            return;
        }
        revokedUserBefore.put(userId, epochMillis);
        if (redis != null) {
            try {
                redis.opsForValue().set(USER_KEY + userId, String.valueOf(epochMillis));
            } catch (RuntimeException ignored) {
                // 同上：内存兜底已写入
            }
        }
        sweepIfNeeded();
    }

    /**
     * 判断某个令牌的签发时间是否早于该用户的吊销时间点。
     */
    public boolean isIssuedBeforeRevoke(Long userId, long issuedAtMillis) {
        if (userId == null) {
            return false;
        }
        Long revokedAt = revokedUserBefore.get(userId);
        if (revokedAt == null && redis != null) {
            try {
                String raw = redis.opsForValue().get(USER_KEY + userId);
                if (raw != null) {
                    revokedAt = Long.valueOf(raw.trim());
                    revokedUserBefore.put(userId, revokedAt);
                }
            } catch (RuntimeException ignored) {
                // Redis 读失败：按未吊销处理
            }
        }
        return revokedAt != null && issuedAtMillis < revokedAt;
    }

    /** 仅供测试观察内部状态 */
    int cachedTokenCount() {
        return revokedJti.size();
    }

    private void sweepIfNeeded() {
        if (revokedJti.size() <= SWEEP_THRESHOLD) {
            return;
        }
        long now = System.currentTimeMillis();
        revokedJti.entrySet().removeIf(e -> e.getValue() == null || e.getValue() <= now);
    }
}
