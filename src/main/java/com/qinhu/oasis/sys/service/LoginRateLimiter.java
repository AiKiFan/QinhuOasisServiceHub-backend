package com.qinhu.oasis.sys.service;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * 登录限流器
 *
 * <p>治理"登录接口无限流，可被在线暴力破解"的问题。采用双维度计数：</p>
 * <ul>
 *   <li><b>账号维度</b>：针对单个用户名连续失败，防止定向爆破某个账号</li>
 *   <li><b>IP 维度</b>：针对同一来源 IP 的连续失败，防止换账号批量尝试</li>
 * </ul>
 *
 * <p>计数存于 Redis，天然带过期时间，锁定期过后自动放开，无需人工解锁。</p>
 *
 * <p><b>为何不按账号+IP 组合计数：</b>攻击者可通过不断更换其中一项绕过组合键，
 * 因此两个维度各自独立计数、分别判定，命中任一即拒绝。</p>
 *
 * @author AiKiFan
 * @date 2026-12-16
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LoginRateLimiter {

    /** 账号维度 key 前缀 */
    private static final String USER_KEY_PREFIX = "login:fail:user:";
    /** IP 维度 key 前缀 */
    private static final String IP_KEY_PREFIX = "login:fail:ip:";

    /** 账号维度失败上限 */
    private static final int MAX_FAILURES_PER_USER = 5;
    /** IP 维度失败上限 */
    private static final int MAX_FAILURES_PER_IP = 20;
    /** 锁定时长（秒），两个维度共用 */
    private static final long LOCK_SECONDS = 900L;

    private final StringRedisTemplate stringRedisTemplate;
    private final I18nUtil i18nUtil;

    /**
     * 检查当前请求是否被限流，命中则抛业务异常
     *
     * @param username 登录用户名
     * @param clientIp 客户端 IP，可能为 null
     * @throws BizException 账号或 IP 维度已达失败上限
     */
    public void checkAllowed(String username, String clientIp) {
        int userFailures = readCounter(USER_KEY_PREFIX + safe(username));
        if (userFailures >= MAX_FAILURES_PER_USER) {
            log.warn("Login blocked by user-level rate limit: username={}", username);
            throw new BizException(ResultCode.PARAM_ERROR,
                    i18nUtil.msg("login.too.frequent", LOCK_SECONDS / 60));
        }

        if (clientIp != null && !clientIp.isBlank()) {
            int ipFailures = readCounter(IP_KEY_PREFIX + clientIp);
            if (ipFailures >= MAX_FAILURES_PER_IP) {
                log.warn("Login blocked by ip-level rate limit: ip={}", clientIp);
                throw new BizException(ResultCode.PARAM_ERROR,
                        "登录尝试过于频繁，请 " + (LOCK_SECONDS / 60) + " 分钟后再试");
            }
        }
    }

    /**
     * 记录一次登录失败，账号与 IP 两个维度分别自增
     *
     * @param username 登录用户名
     * @param clientIp 客户端 IP，可能为 null
     */
    public void recordFailure(String username, String clientIp) {
        incrementWithTtl(USER_KEY_PREFIX + safe(username));
        if (clientIp != null && !clientIp.isBlank()) {
            incrementWithTtl(IP_KEY_PREFIX + clientIp);
        }
    }

    /**
     * 登录成功后清除账号维度计数
     *
     * <p>只清账号维度：IP 维度的累计用于防范同一来源的批量尝试，
     * 不应因某个账号偶然登录成功而被清空。</p>
     *
     * @param username 登录成功的用户名
     */
    public void recordSuccess(String username) {
        stringRedisTemplate.delete(USER_KEY_PREFIX + safe(username));
    }

    // ───────────── 私有辅助方法 ─────────────

    /**
     * 自增计数，并在首次创建时设置过期时间
     * <p>仅在计数为 1（即首次失败）时设置 TTL，避免每次失败都把锁定窗口向后推，
     * 否则持续攻击会让窗口无限延长。</p>
     */
    private void incrementWithTtl(String key) {
        Long count = stringRedisTemplate.opsForValue().increment(key);
        if (count != null && count == 1L) {
            stringRedisTemplate.expire(key, LOCK_SECONDS, TimeUnit.SECONDS);
        }
    }

    /**
     * 读取计数，非法值按 0 处理，避免 Redis 数据异常导致登录接口 500
     */
    private int readCounter(String key) {
        String raw = stringRedisTemplate.opsForValue().get(key);
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            log.warn("Malformed login failure counter, treating as 0: key={}, value={}", key, raw);
            return 0;
        }
    }

    private String safe(String value) {
        return value == null ? "" : value.trim().toLowerCase();
    }
}
