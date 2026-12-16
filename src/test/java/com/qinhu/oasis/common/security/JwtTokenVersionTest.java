package com.qinhu.oasis.common.security;

import com.qinhu.oasis.common.constant.UserRole;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * JWT 版本（token version）机制测试
 *
 * <p>解决「改密/降权/禁用后旧 Token 在有效期内仍可用」的问题：
 * Token 载荷携带签发时的 {@code ver}，鉴权时与数据库中的
 * {@code sys_user.token_version} 比对，不一致即失效。</p>
 *
 * @author AiKiFan
 */
@DisplayName("JwtUtil Token 版本机制")
class JwtTokenVersionTest {

    private static final String SECRET =
            "qinhu-oasis-unit-test-secret-key-at-least-256-bits-long-for-hs256-algorithm";

    private final JwtUtil jwtUtil = new JwtUtil(SECRET, 604800L);

    @Nested
    @DisplayName("签发")
    class Issue {

        @Test
        @DisplayName("Token 载荷包含 ver claim，且等于签发时传入的版本号")
        void shouldEmbedTokenVersion() {
            String token = jwtUtil.generateToken(1L, UserRole.TOURIST, 0);

            Claims claims = jwtUtil.parseToken(token);

            assertThat(claims.get("ver", Integer.class)).isEqualTo(0);
        }

        @Test
        @DisplayName("版本号递增后签发的 Token 携带新版本")
        void shouldEmbedIncrementedVersion() {
            String token = jwtUtil.generateToken(1L, UserRole.TOURIST, 3);

            Claims claims = jwtUtil.parseToken(token);

            assertThat(claims.get("ver", Integer.class)).isEqualTo(3);
        }

        @Test
        @DisplayName("同一用户不同版本签发的 Token 不同")
        void shouldDifferAcrossVersions() {
            String v0 = jwtUtil.generateToken(1L, UserRole.TOURIST, 0);
            String v1;
            try {
                Thread.sleep(1100L);
                v1 = jwtUtil.generateToken(1L, UserRole.TOURIST, 1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }

            assertThat(v0).isNotEqualTo(v1);
            assertThat(jwtUtil.parseToken(v0).get("ver", Integer.class)).isZero();
            assertThat(jwtUtil.parseToken(v1).get("ver", Integer.class)).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("校验")
    class Validate {

        @Test
        @DisplayName("版本一致时校验通过")
        void shouldAcceptWhenVersionMatches() {
            String token = jwtUtil.generateToken(7L, UserRole.STUDENT, 2);
            Claims claims = jwtUtil.parseToken(token);

            assertThat(jwtUtil.isTokenVersionValid(claims, 2)).isTrue();
        }

        @Test
        @DisplayName("数据库版本更高时（改密/降权/禁用后）拒绝旧 Token")
        void shouldRejectWhenDbVersionIsHigher() {
            String token = jwtUtil.generateToken(7L, UserRole.STUDENT, 2);
            Claims claims = jwtUtil.parseToken(token);

            assertThat(jwtUtil.isTokenVersionValid(claims, 3))
                    .as("用户改密后 token_version 自增，旧 Token 必须失效")
                    .isFalse();
        }

        @Test
        @DisplayName("数据库版本更低时也拒绝（异常场景，保守处理）")
        void shouldRejectWhenDbVersionIsLower() {
            String token = jwtUtil.generateToken(7L, UserRole.STUDENT, 5);
            Claims claims = jwtUtil.parseToken(token);

            assertThat(jwtUtil.isTokenVersionValid(claims, 4)).isFalse();
        }

        @Test
        @DisplayName("数据库版本为 null（老数据未初始化）时拒绝，强制重新登录")
        void shouldRejectWhenDbVersionIsNull() {
            String token = jwtUtil.generateToken(7L, UserRole.STUDENT, 0);
            Claims claims = jwtUtil.parseToken(token);

            assertThat(jwtUtil.isTokenVersionValid(claims, null)).isFalse();
        }

        @Test
        @DisplayName("Token 未携带 ver claim 时拒绝（老 Token 或伪造）")
        void shouldRejectWhenClaimMissing() {
            io.jsonwebtoken.Claims claims = io.jsonwebtoken.Jwts.claims()
                    .subject("7")
                    .build();

            assertThat(jwtUtil.isTokenVersionValid(claims, 0)).isFalse();
        }
    }

    @Nested
    @DisplayName("向后兼容")
    class BackwardCompatibility {

        @Test
        @DisplayName("保留原两参数签名，等价于版本 0")
        void shouldKeepLegacySignature() {
            String token = jwtUtil.generateToken(1L, UserRole.ADMIN);

            Claims claims = jwtUtil.parseToken(token);

            assertThat(claims.get("ver", Integer.class)).isZero();
        }
    }
}
