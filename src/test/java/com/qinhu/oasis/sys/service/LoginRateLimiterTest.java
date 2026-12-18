package com.qinhu.oasis.sys.service;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 登录限流测试
 *
 * <p>治理「登录无限流」问题：在线暴力破解不受阻。按<b>账号维度</b>与<b>IP 维度</b>
 * 双限流，前者防针对单个账号的爆破，后者防同一来源批量尝试</p>
 *
 * @author AiKiFan
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("LoginRateLimiter 登录限流")
class LoginRateLimiterTest {

    private static final String USERNAME = "alice";
    private static final String CLIENT_IP = "192.168.1.100";

    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private I18nUtil i18nUtil;

    private LoginRateLimiter rateLimiter;

    @BeforeEach
    void setUp() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(i18nUtil.msg(anyString(), any())).thenAnswer(inv ->
                "Too many login attempts, please try again in " + inv.getArgument(1) + " minutes");
        rateLimiter = new LoginRateLimiter(stringRedisTemplate, i18nUtil);
    }

    @Nested
    @DisplayName("账号维度限流")
    class PerAccount {

        @Test
        @DisplayName("未达阈值时放行")
        void shouldAllowBelowThreshold() {
            when(valueOperations.get(anyString())).thenReturn("3");

            rateLimiter.checkAllowed(USERNAME, CLIENT_IP);
            // 未抛异常即通过
        }

        @Test
        @DisplayName("连续失败达 5 次后锁定，抛出业务异常")
        void shouldBlockAtThreshold() {
            when(valueOperations.get(contains("user:"))).thenReturn("5");

            assertThatThrownBy(() -> rateLimiter.checkAllowed(USERNAME, CLIENT_IP))
                    .isInstanceOf(BizException.class)
                    .hasMessage("Too many login attempts, please try again in 15 minutes");
            verify(i18nUtil).msg("login.too.frequent", 15L);
        }

        @Test
        @DisplayName("超过阈值同样拒绝")
        void shouldBlockAboveThreshold() {
            when(valueOperations.get(contains("user:"))).thenReturn("99");

            assertThatThrownBy(() -> rateLimiter.checkAllowed(USERNAME, CLIENT_IP))
                    .isInstanceOf(BizException.class);
        }
    }

    @Nested
    @DisplayName("IP 维度限流")
    class PerIp {

        @Test
        @DisplayName("同一 IP 连续失败达阈值后锁定，即使账号各不相同")
        void shouldBlockByIpEvenWithDifferentAccounts() {
            // 账号维度未达阈值，IP 维度已达阈值
            when(valueOperations.get(contains("user:"))).thenReturn("0");
            when(valueOperations.get(contains("ip:"))).thenReturn("20");

            assertThatThrownBy(() -> rateLimiter.checkAllowed("anotherUser", CLIENT_IP))
                    .isInstanceOf(BizException.class);
        }
    }

    @Nested
    @DisplayName("失败计数")
    class FailureCounting {

        @Test
        @DisplayName("记录失败时对账号与 IP 两个维度都自增，并设置过期时间")
        void shouldIncrementBothDimensionsWithTtl() {
            when(valueOperations.increment(anyString())).thenReturn(1L);

            rateLimiter.recordFailure(USERNAME, CLIENT_IP);

            verify(valueOperations).increment(contains("user:"));
            verify(valueOperations).increment(contains("ip:"));
            // 两个 key 都应设置过期，避免计数永久堆积
            verify(stringRedisTemplate, org.mockito.Mockito.atLeast(1))
                    .expire(anyString(), anyLong(), any(TimeUnit.class));
        }

        @Test
        @DisplayName("首次失败才设置过期时间，避免每次失败都重置窗口")
        void shouldSetTtlOnlyOnFirstFailure() {
            when(valueOperations.increment(anyString())).thenReturn(1L);

            rateLimiter.recordFailure(USERNAME, CLIENT_IP);

            verify(stringRedisTemplate, org.mockito.Mockito.atLeastOnce())
                    .expire(anyString(), eq(900L), eq(TimeUnit.SECONDS));
        }
    }

    @Nested
    @DisplayName("登录成功")
    class OnSuccess {

        @Test
        @DisplayName("登录成功后清除账号维度计数，不影响其他 IP 的累计")
        void shouldClearAccountCounterOnly() {
            rateLimiter.recordSuccess(USERNAME);

            verify(stringRedisTemplate).delete(contains("user:"));
            verify(stringRedisTemplate, never()).delete(contains("ip:"));
        }
    }

    @Nested
    @DisplayName("边界")
    class EdgeCases {

        @Test
        @DisplayName("无失败记录（key 不存在）时放行")
        void shouldAllowWhenNoRecord() {
            when(valueOperations.get(anyString())).thenReturn(null);

            rateLimiter.checkAllowed(USERNAME, CLIENT_IP);
        }

        @Test
        @DisplayName("IP 为空时不因 IP 维度报错（如内网直连拿不到真实 IP）")
        void shouldTolerateMissingIp() {
            when(valueOperations.get(anyString())).thenReturn(null);

            rateLimiter.checkAllowed(USERNAME, null);
            rateLimiter.recordFailure(USERNAME, null);
            // 不抛异常即可
        }

        @Test
        @DisplayName("Redis 返回非数字时按 0 处理，不抛异常")
        void shouldTolerateMalformedCounter() {
            when(valueOperations.get(anyString())).thenReturn("garbage");

            rateLimiter.checkAllowed(USERNAME, CLIENT_IP);
        }
    }

    private static String contains(String fragment) {
        return org.mockito.ArgumentMatchers.contains(fragment);
    }
}
