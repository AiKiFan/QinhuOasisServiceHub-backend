package com.qinhu.oasis.common.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT Token 生成与解析工具（基于 jjwt 0.12.5，HS256 算法）
 * <p>Token 载荷：sub=userId、role=用户角色、ver=令牌版本、iat=签发时间、exp=过期时间</p>
 * <p>{@code ver} 与 {@code sys_user.token_version} 比对，用于在用户改密、改角色或
 * 被禁用后立即使旧 Token 失效，而不必等其自然过期。</p>
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
@Slf4j
@Component
public class JwtUtil {

    private final SecretKey key;
    private final long expiration;

    public JwtUtil(
            @Value("${jwt.secret}") String secret,
            @Value("${jwt.expiration}") long expiration) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expiration = expiration;
    }

    /** 令牌版本 claim 名称 */
    private static final String CLAIM_TOKEN_VERSION = "ver";

    /**
     * 生成 JWT Token（默认令牌版本 0）
     *
     * @param userId 用户 ID
     * @param role   用户角色（参见 {@link com.qinhu.oasis.common.constant.UserRole}）
     * @return 签名后的 JWT 字符串
     */
    public String generateToken(Long userId, Integer role) {
        return generateToken(userId, role, 0);
    }

    /**
     * 生成带令牌版本的 JWT Token
     *
     * @param userId       用户 ID
     * @param role         用户角色
     * @param tokenVersion 用户当前的令牌版本，写入 ver claim
     * @return 签名后的 JWT 字符串
     */
    public String generateToken(Long userId, Integer role, Integer tokenVersion) {
        Date now = new Date();
        Date exp = new Date(now.getTime() + expiration * 1000L);
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("role", role)
                .claim(CLAIM_TOKEN_VERSION, tokenVersion == null ? 0 : tokenVersion)
                .issuedAt(now)
                .expiration(exp)
                .signWith(key)
                .compact();
    }

    /**
     * 校验 Token 中的令牌版本与数据库中的当前版本是否一致
     * <p>改密、改角色、禁用账号时数据库版本自增，旧 Token 的 ver 便不再匹配，
     * 从而实现"立即失效"。任一侧缺失时一律拒绝，采取保守策略。</p>
     *
     * @param claims        已解析的 Token 载荷
     * @param currentVersion 数据库中的当前令牌版本
     * @return true 表示版本一致、Token 仍有效
     */
    public boolean isTokenVersionValid(Claims claims, Integer currentVersion) {
        if (claims == null || currentVersion == null) {
            return false;
        }
        Integer tokenVersion = claims.get(CLAIM_TOKEN_VERSION, Integer.class);
        return tokenVersion != null && tokenVersion.equals(currentVersion);
    }

    /**
     * 解析并校验 JWT Token，返回载荷 Claims
     *
     * @param token JWT 字符串
     * @return 解析后的载荷
     * @throws io.jsonwebtoken.JwtException Token 无效或已过期时抛出
     */
    public Claims parseToken(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
