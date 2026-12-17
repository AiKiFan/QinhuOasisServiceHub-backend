package com.qinhu.oasis.sys.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 密码规则校验测试
 *
 * <p>回归一个真实的不一致：注册原为 6 位、重置与改密为 8 位，且全链路都没有复杂度要求。
 * 弱密码在登录限流之外只剩 Argon2id 一道防线，因此统一到「8-50 位 + 同时含字母和数字」。</p>
 *
 * <p>这里直接跑 Bean Validation，不经过 Spring 上下文，因此断言的是字段名而非文案——
 * 文案由 i18n/messages*.properties 提供，运行期才解析。</p>
 *
 * @author AiKiFan
 */
@DisplayName("密码规则校验")
class PasswordRulesValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void init() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void close() {
        if (factory != null) {
            factory.close();
        }
    }

    private static Set<String> violated(Object bean) {
        return validator.validate(bean).stream()
                .map(ConstraintViolation::getPropertyPath)
                .map(Object::toString)
                .collect(Collectors.toSet());
    }

    private static RegisterReq registerReq(String password) {
        RegisterReq req = new RegisterReq();
        req.setUsername("alice");
        req.setPassword(password);
        req.setPhone("13800138000");
        req.setEmail("alice@example.com");
        return req;
    }

    private static ResetPasswordReq resetReq(String newPassword) {
        ResetPasswordReq req = new ResetPasswordReq();
        req.setAccount("alice");
        req.setEmail("alice@example.com");
        req.setVerifyCode("123456");
        req.setNewPassword(newPassword);
        return req;
    }

    private static ChangePasswordReq changeReq(String newPassword) {
        ChangePasswordReq req = new ChangePasswordReq();
        req.setNewPassword(newPassword);
        req.setEmail("alice@example.com");
        req.setVerifyCode("123456");
        return req;
    }

    @Nested
    @DisplayName("注册")
    class Register {

        @Test
        @DisplayName("合法密码通过：字母 + 数字，长度达标")
        void validPasswordPasses() {
            assertThat(violated(registerReq("abc12345"))).isEmpty();
        }

        @Test
        @DisplayName("回归：6 位密码不再放行，注册下限已统一到 8 位")
        void sixCharPasswordRejected() {
            assertThat(violated(registerReq("abc123"))).contains("password");
        }

        @Test
        @DisplayName("纯数字被拒，能挡掉 12345678 这类弱密码")
        void digitsOnlyRejected() {
            assertThat(violated(registerReq("12345678"))).contains("password");
        }

        @Test
        @DisplayName("纯字母被拒")
        void lettersOnlyRejected() {
            assertThat(violated(registerReq("abcdefgh"))).contains("password");
        }

        @Test
        @DisplayName("超长密码被拒")
        void overlongRejected() {
            assertThat(violated(registerReq("a1" + "x".repeat(49)))).contains("password");
        }

        @Test
        @DisplayName("密码为空被拒")
        void blankRejected() {
            assertThat(violated(registerReq(""))).contains("password");
        }
    }

    @Nested
    @DisplayName("忘记密码重置")
    class ResetPassword {

        @Test
        @DisplayName("合法新密码通过")
        void validPasswordPasses() {
            assertThat(violated(resetReq("abc12345"))).isEmpty();
        }

        @Test
        @DisplayName("纯数字被拒")
        void digitsOnlyRejected() {
            assertThat(violated(resetReq("12345678"))).contains("newPassword");
        }

        @Test
        @DisplayName("不足 8 位被拒")
        void tooShortRejected() {
            assertThat(violated(resetReq("abc123"))).contains("newPassword");
        }
    }

    @Nested
    @DisplayName("已登录改密")
    class ChangePassword {

        @Test
        @DisplayName("合法新密码通过")
        void validPasswordPasses() {
            assertThat(violated(changeReq("abc12345"))).isEmpty();
        }

        @Test
        @DisplayName("纯数字被拒")
        void digitsOnlyRejected() {
            assertThat(violated(changeReq("12345678"))).contains("newPassword");
        }

        @Test
        @DisplayName("不足 8 位被拒")
        void tooShortRejected() {
            assertThat(violated(changeReq("abc123"))).contains("newPassword");
        }

        @Test
        @DisplayName("三处入口长度下限一致：7 位在注册、重置、改密都应被拒")
        void sevenCharsRejectedEverywhere() {
            String seven = "abc1234";
            assertThat(violated(registerReq(seven))).contains("password");
            assertThat(violated(resetReq(seven))).contains("newPassword");
            assertThat(violated(changeReq(seven))).contains("newPassword");
        }
    }
}
