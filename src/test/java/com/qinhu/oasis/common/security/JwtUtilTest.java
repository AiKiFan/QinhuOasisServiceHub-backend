package com.qinhu.oasis.common.security;

import com.qinhu.oasis.common.constant.UserRole;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link JwtUtil} 单元测试：Token 签发、解析、过期与篡改校验
 * <p>纯单元测试，不依赖 Spring 容器与外部服务</p>
 *
 * @author AiKiFan
 */
@DisplayName("JwtUtil Token 生成与解析")
class JwtUtilTest {

    private static final String SECRET =
            "qinhu-oasis-unit-test-secret-key-at-least-256-bits-long-for-hs256-algorithm";
    private static final long EXPIRATION_SECONDS = 604800L;

    private final JwtUtil jwtUtil = new JwtUtil(SECRET, EXPIRATION_SECONDS);

    @Nested
    @DisplayName("生成 Token")
    class GenerateToken {

        @Test
        @DisplayName("生成的 Token 可被同一密钥解析出正确的 userId 与 role")
        void shouldRoundTripSubjectAndRole() {
            String token = jwtUtil.generateToken(42L, UserRole.ADMIN);

            Claims claims = jwtUtil.parseToken(token);

            assertThat(claims.getSubject()).isEqualTo("42");
            assertThat(claims.get("role", Integer.class)).isEqualTo(UserRole.ADMIN);
        }

        @Test
        @DisplayName("Token 载荷包含签发时间与过期时间，且过期时间为签发时间加上配置时长")
        void shouldSetIssuedAtAndExpiration() {
            String token = jwtUtil.generateToken(1L, UserRole.TOURIST);

            Claims claims = jwtUtil.parseToken(token);

            assertThat(claims.getIssuedAt()).isNotNull();
            assertThat(claims.getExpiration()).isNotNull();
            long diffSeconds = (claims.getExpiration().getTime() - claims.getIssuedAt().getTime()) / 1000;
            assertThat(diffSeconds).isEqualTo(EXPIRATION_SECONDS);
        }

        @Test
        @DisplayName("相同用户两次生成 Token 内容不同（含签发时间戳）")
        void shouldProduceDistinctTokensForSameUser() throws InterruptedException {
            String first = jwtUtil.generateToken(7L, UserRole.TOURIST);
            Thread.sleep(1100L);
            String second = jwtUtil.generateToken(7L, UserRole.TOURIST);

            assertThat(first).isNotEqualTo(second);
        }

        @Test
        @DisplayName("三种角色均可正确往返")
        void shouldRoundTripAllRoles() {
            for (int role : new int[]{UserRole.TOURIST, UserRole.STUDENT, UserRole.ADMIN}) {
                Claims claims = jwtUtil.parseToken(jwtUtil.generateToken(9L, role));
                assertThat(claims.get("role", Integer.class)).isEqualTo(role);
            }
        }
    }

    @Nested
    @DisplayName("解析非法 Token")
    class ParseInvalidToken {

        @Test
        @DisplayName("使用其他密钥签发的 Token 应被拒绝（签名校验生效）")
        void shouldRejectTokenSignedWithDifferentKey() {
            JwtUtil attacker = new JwtUtil(
                    "attacker-controlled-secret-key-at-least-256-bits-long-for-hs256-algorithm", EXPIRATION_SECONDS);
            String forged = attacker.generateToken(1L, UserRole.ADMIN);

            assertThatThrownBy(() -> jwtUtil.parseToken(forged))
                    .isInstanceOf(JwtException.class);
        }

        @Test
        @DisplayName("已过期的 Token 抛出 ExpiredJwtException")
        void shouldRejectExpiredToken() {
            JwtUtil expiredIssuer = new JwtUtil(SECRET, -3600L);
            String expired = expiredIssuer.generateToken(1L, UserRole.TOURIST);

            assertThatThrownBy(() -> jwtUtil.parseToken(expired))
                    .isInstanceOf(ExpiredJwtException.class);
        }

        @Test
        @DisplayName("结构非法的字符串抛出 JwtException")
        void shouldRejectMalformedToken() {
            assertThatThrownBy(() -> jwtUtil.parseToken("not-a-jwt"))
                    .isInstanceOf(JwtException.class);
        }

        @Test
        @DisplayName("被篡改载荷的 Token 抛出 JwtException")
        void shouldRejectTamperedPayload() {
            String token = jwtUtil.generateToken(1L, UserRole.TOURIST);
            String[] parts = token.split("\\.");
            // 篡改 payload 段：替换为管理员角色，签名不再匹配
            String tamperedPayload = java.util.Base64.getUrlEncoder().withoutPadding()
                    .encodeToString("{\"sub\":\"1\",\"role\":2}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String tampered = parts[0] + "." + tamperedPayload + "." + parts[2];

            assertThatThrownBy(() -> jwtUtil.parseToken(tampered))
                    .isInstanceOf(JwtException.class);
        }
    }
}
