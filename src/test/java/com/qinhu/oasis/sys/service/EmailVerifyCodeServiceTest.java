package com.qinhu.oasis.sys.service;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.result.ResultCode;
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
 * 邮箱验证码服务测试
 *
 * <p>验证码是找回密码的唯一凭据，因此这里覆盖三类风险：</p>
 * <ol>
 *   <li>重发太快 → 受害者邮箱被"邮件炸弹"淹没</li>
 *   <li>暴力枚举 → 6 位数字只有 100 万种可能，不限次数就能猜出来</li>
 *   <li>一码多用 → 验证码用过后必须立即失效</li>
 * </ol>
 *
 * @author AiKiFan
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("EmailVerifyCodeService 邮箱验证码")
class EmailVerifyCodeServiceTest {

    private static final String SCENE = "reset-password";
    private static final String EMAIL = "user@example.com";
    private static final String CODE_KEY = "verify:code:reset-password:user@example.com";
    private static final String COOLDOWN_KEY = "verify:cooldown:reset-password:user@example.com";
    private static final String ATTEMPT_KEY = "verify:attempt:reset-password:user@example.com";

    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;

    private EmailVerifyCodeService service;

    @BeforeEach
    void setUp() {
        service = new EmailVerifyCodeService(stringRedisTemplate);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @Nested
    @DisplayName("签发验证码")
    class Issue {

        @Test
        @DisplayName("正常签发：6 位数字，写入 Redis 并设 5 分钟过期")
        void issuesSixDigitCodeWithTtl() {
            when(stringRedisTemplate.hasKey(COOLDOWN_KEY)).thenReturn(false);

            String code = service.issueCode(SCENE, EMAIL);

            assertThat(code).hasSize(6).containsOnlyDigits();
            verify(valueOperations).set(eq(CODE_KEY), eq(code), eq(300L), eq(TimeUnit.SECONDS));
        }

        @Test
        @DisplayName("签发时设置冷却键，阻止短时间重复发送")
        void setsCooldownKey() {
            when(stringRedisTemplate.hasKey(COOLDOWN_KEY)).thenReturn(false);

            service.issueCode(SCENE, EMAIL);

            verify(valueOperations).set(eq(COOLDOWN_KEY), eq("1"), eq(60L), eq(TimeUnit.SECONDS));
        }

        @Test
        @DisplayName("冷却期内重复请求被拒（防邮件炸弹）")
        void rejectsWithinCooldown() {
            when(stringRedisTemplate.hasKey(COOLDOWN_KEY)).thenReturn(true);

            assertThatThrownBy(() -> service.issueCode(SCENE, EMAIL))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.VERIFY_CODE_TOO_FREQUENT);

            verify(valueOperations, never()).set(anyString(), anyString(), anyLong(), any(TimeUnit.class));
        }

        @Test
        @DisplayName("重新签发会清掉上次的失败计数")
        void resetsAttemptCounter() {
            when(stringRedisTemplate.hasKey(COOLDOWN_KEY)).thenReturn(false);

            service.issueCode(SCENE, EMAIL);

            verify(stringRedisTemplate).delete(ATTEMPT_KEY);
        }

        @Test
        @DisplayName("邮箱大小写与空格归一化，避免绕过冷却")
        void normalizesEmail() {
            when(stringRedisTemplate.hasKey(COOLDOWN_KEY)).thenReturn(false);

            service.issueCode(SCENE, "  User@Example.COM  ");

            verify(valueOperations).set(eq(CODE_KEY), anyString(), anyLong(), any(TimeUnit.class));
        }

        @Test
        @DisplayName("两次签发的验证码不复用（随机性）")
        void generatesDifferentCodes() {
            when(stringRedisTemplate.hasKey(COOLDOWN_KEY)).thenReturn(false);

            String first = service.issueCode(SCENE, EMAIL);
            String second = service.issueCode(SCENE, EMAIL);

            // 极小概率相等，但若实现里写死了常量就会稳定失败
            assertThat(first).isNotEqualTo(second);
        }
    }

    @Nested
    @DisplayName("校验验证码")
    class Verify {

        @Test
        @DisplayName("验证码正确：通过并立即删除，保证一次性使用")
        void acceptsCorrectCodeAndConsumesIt() {
            when(valueOperations.get(CODE_KEY)).thenReturn("123456");

            service.verifyCode(SCENE, EMAIL, "123456");

            verify(stringRedisTemplate).delete(CODE_KEY);
            verify(stringRedisTemplate).delete(ATTEMPT_KEY);
        }

        @Test
        @DisplayName("验证码不存在或已过期：拒绝")
        void rejectsMissingCode() {
            when(valueOperations.get(CODE_KEY)).thenReturn(null);

            assertThatThrownBy(() -> service.verifyCode(SCENE, EMAIL, "123456"))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.VERIFY_CODE_INVALID);
        }

        @Test
        @DisplayName("验证码错误：拒绝并累加失败次数")
        void rejectsWrongCodeAndCountsAttempt() {
            when(valueOperations.get(CODE_KEY)).thenReturn("123456");
            when(valueOperations.get(ATTEMPT_KEY)).thenReturn(null);
            when(valueOperations.increment(ATTEMPT_KEY)).thenReturn(1L);

            assertThatThrownBy(() -> service.verifyCode(SCENE, EMAIL, "000000"))
                    .isInstanceOf(BizException.class);

            verify(valueOperations).increment(ATTEMPT_KEY);
            // 错误时不能消费掉验证码，用户还有机会重试
            verify(stringRedisTemplate, never()).delete(CODE_KEY);
        }

        @Test
        @DisplayName("错误次数达上限：作废验证码，防暴力枚举")
        void rejectsAfterMaxAttempts() {
            when(valueOperations.get(CODE_KEY)).thenReturn("123456");
            when(valueOperations.get(ATTEMPT_KEY)).thenReturn("5");

            assertThatThrownBy(() -> service.verifyCode(SCENE, EMAIL, "123456"))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.VERIFY_CODE_INVALID);

            // 即使验证码本身是对的，超限后也必须作废
            verify(stringRedisTemplate).delete(CODE_KEY);
            verify(stringRedisTemplate).delete(ATTEMPT_KEY);
        }

        @Test
        @DisplayName("计数异常值按 0 处理，不因 Redis 脏数据 500")
        void toleratesMalformedCounter() {
            when(valueOperations.get(CODE_KEY)).thenReturn("123456");
            when(valueOperations.get(ATTEMPT_KEY)).thenReturn("not-a-number");

            service.verifyCode(SCENE, EMAIL, "123456");

            verify(stringRedisTemplate).delete(CODE_KEY);
        }

        @Test
        @DisplayName("提交的验证码带空格也能通过（容错）")
        void trimsSubmittedCode() {
            when(valueOperations.get(CODE_KEY)).thenReturn("123456");

            service.verifyCode(SCENE, EMAIL, "  123456  ");

            verify(stringRedisTemplate).delete(CODE_KEY);
        }

        @Test
        @DisplayName("提交 null 验证码时拒绝而非抛 NPE")
        void rejectsNullCode() {
            when(valueOperations.get(CODE_KEY)).thenReturn("123456");
            when(valueOperations.get(ATTEMPT_KEY)).thenReturn(null);

            assertThatThrownBy(() -> service.verifyCode(SCENE, EMAIL, null))
                    .isInstanceOf(BizException.class);
        }
    }

    @Nested
    @DisplayName("清理")
    class Clear {

        @Test
        @DisplayName("清理会同时删除验证码与失败计数")
        void clearsBothKeys() {
            service.clear(SCENE, EMAIL);

            verify(stringRedisTemplate).delete(CODE_KEY);
            verify(stringRedisTemplate).delete(ATTEMPT_KEY);
        }
    }
}