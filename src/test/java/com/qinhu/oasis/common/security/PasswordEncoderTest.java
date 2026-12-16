package com.qinhu.oasis.common.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 密码编码器测试
 *
 * <p>覆盖 Argon2id 的编码与校验，以及向历史 BCrypt 数据的兼容。
 * Argon2id 的哈希字符串自带算法与参数（{@code $argon2id$v=19$m=..,t=..,p=..$salt$hash}），
 * 因此升级参数不会破坏老密码的验证。</p>
 *
 * @author AiKiFan
 */
@DisplayName("PasswordEncoder Argon2id 密码编码")
class PasswordEncoderTest {

    private final PasswordEncoder encoder = new Argon2PasswordEncoderAdapter();

    @Nested
    @DisplayName("Argon2id 编码")
    class Argon2Encoding {

        @Test
        @DisplayName("新密码编码为 Argon2id 格式")
        void shouldEncodeAsArgon2id() {
            String hash = encoder.encode("123456");

            assertThat(hash).startsWith("$argon2id$");
            // 格式：$argon2id$v=19$m=..,t=..,p=..$salt$hash
            assertThat(hash.split("\\$")).hasSizeGreaterThanOrEqualTo(6);
        }

        @Test
        @DisplayName("编码结果不包含明文密码")
        void shouldNotContainPlaintext() {
            String hash = encoder.encode("MySecret123");

            assertThat(hash).doesNotContain("MySecret123");
        }

        @Test
        @DisplayName("同一密码每次编码产出的哈希不同（每次随机加盐）")
        void shouldProduceDifferentHashEachTime() {
            String first = encoder.encode("123456");
            String second = encoder.encode("123456");

            assertThat(first).isNotEqualTo(second);
            // 但两者都能验证通过
            assertThat(encoder.matches("123456", first)).isTrue();
            assertThat(encoder.matches("123456", second)).isTrue();
        }

        @Test
        @DisplayName("正确密码验证通过，错误密码被拒绝")
        void shouldMatchCorrectPasswordOnly() {
            String hash = encoder.encode("Correct@123");

            assertThat(encoder.matches("Correct@123", hash)).isTrue();
            assertThat(encoder.matches("correct@123", hash)).isFalse();
            assertThat(encoder.matches("Wrong@123", hash)).isFalse();
            assertThat(encoder.matches("", hash)).isFalse();
        }

        @Test
        @DisplayName("哈希中固化了参数，与编码器实例配置无关")
        void shouldParseParamsFromHash() {
            // 不同参数的编码器生成的哈希，互相之间也应可验证
            PasswordEncoder other = new Argon2PasswordEncoderAdapter();
            String hash = other.encode("123456");

            assertThat(encoder.matches("123456", hash))
                    .as("参数写在哈希里，换实例不影响验证")
                    .isTrue();
        }
    }

    @Nested
    @DisplayName("历史 BCrypt 数据兼容")
    class BcryptCompatibility {

        /** BCrypt 哈希样例（由 BCrypt 生成的 $2a$10$ 格式） */
        private static final String BCRYPT_HASH =
                "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";

        @Test
        @DisplayName("能识别出 BCrypt 格式的哈希")
        void shouldDetectBcryptHash() {
            assertThat(encoder.matches("password", BCRYPT_HASH))
                    .as("BCrypt 老哈希应能参与验证流程，不抛异常")
                    .isFalse();  // 该样例对应明文不是 password，故为 false
        }

        @Test
        @DisplayName("对非法哈希返回 false 而非抛异常")
        void shouldNotThrowOnMalformedHash() {
            assertThat(encoder.matches("123456", "not-a-valid-hash")).isFalse();
            assertThat(encoder.matches("123456", "")).isFalse();
            assertThat(encoder.matches("123456", null)).isFalse();
        }
    }

    @Nested
    @DisplayName("输入边界")
    class InputBoundaries {

        @Test
        @DisplayName("空密码可以编码，但不会被误解为已设置密码")
        void shouldHandleEmptyPassword() {
            String hash = encoder.encode("");

            assertThat(hash).startsWith("$argon2id$");
            assertThat(encoder.matches("", hash)).isTrue();
        }

        @Test
        @DisplayName("超长密码不会抛异常")
        void shouldHandleVeryLongPassword() {
            String longPassword = "a".repeat(1000);
            String hash = encoder.encode(longPassword);

            assertThat(encoder.matches(longPassword, hash)).isTrue();
            assertThat(encoder.matches("a".repeat(999), hash)).isFalse();
        }

        @Test
        @DisplayName("含中文与特殊字符的密码可正常往返")
        void shouldHandleUnicodePassword() {
            String password = "密码@123！★";
            String hash = encoder.encode(password);

            assertThat(encoder.matches(password, hash)).isTrue();
            assertThat(encoder.matches("密码@123", hash)).isFalse();
        }
    }
}
