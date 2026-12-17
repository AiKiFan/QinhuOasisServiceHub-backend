package com.qinhu.oasis.common.security;

import cn.hutool.crypto.digest.BCrypt;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Argon2id 密码编码器（默认实现）
 *
 * <p>Argon2id 是当前推荐的密码哈希算法：内存硬（memory-hard），
 * 抗 GPU/ASIC 并行爆破，优于 BCrypt。参数固定在本类中，
 * 从结构上避免出现「不同调用点使用不同成本因子」的问题。</p>
 *
 * <p><b>参数写在哈希里：</b>产出格式为
 * {@code $argon2id$v=19$m=16384,t=2,p=1$<salt>$<hash>}，
 * 算法与参数自带，因此后续调整参数不会破坏历史哈希的验证。</p>
 *
 * <p><b>兼容历史 BCrypt 数据：</b>检测到 {@code $2a$/$2b$/$2y$} 前缀时
 * 交由 BCrypt 校验，使迁移期间新旧密码都能正常登录。</p>
 *
 * @author AiKiFan
 * @date 2026-12-16
 */
@Slf4j
@Component
public class Argon2PasswordEncoderAdapter implements PasswordEncoder {

    // ── Argon2id 参数（集中在此，单一来源）──────────────────────
    /** 盐长度（字节） */
    private static final int SALT_LENGTH = 16;
    /** 输出哈希长度（字节） */
    private static final int HASH_LENGTH = 32;
    /** 并行度 */
    private static final int PARALLELISM = 1;
    /** 内存开销（KB），16384 = 16MB */
    private static final int MEMORY_KB = 16384;
    /** 迭代次数 */
    private static final int ITERATIONS = 2;

    /** Argon2id 哈希前缀 */
    private static final String ARGON2_PREFIX = "$argon2id$";

    private final Argon2PasswordEncoder delegate =
            new Argon2PasswordEncoder(SALT_LENGTH, HASH_LENGTH, PARALLELISM, MEMORY_KB, ITERATIONS);

    @Override
    public String encode(CharSequence rawPassword) {
        return delegate.encode(rawPassword);
    }

    @Override
    public boolean matches(CharSequence rawPassword, String encodedPassword) {
        if (rawPassword == null || encodedPassword == null || encodedPassword.isBlank()) {
            return false;
        }
        String hash = encodedPassword.trim();
        try {
            if (hash.startsWith(ARGON2_PREFIX)) {
                return delegate.matches(rawPassword, hash);
            }
            if (isBcryptHash(hash)) {
                // 历史数据兼容：迁移期间老账号仍可登录
                return BCrypt.checkpw(rawPassword.toString(), hash);
            }
            log.warn("Unrecognized password hash format, rejecting. prefix={}",
                    hash.length() >= 7 ? hash.substring(0, 7) : hash);
            return false;
        } catch (Exception e) {
            // 哈希损坏或格式异常时拒绝，不向上抛出让登录接口 500
            log.warn("Password verification failed due to malformed hash", e);
            return false;
        }
    }

    /**
     * 判断是否为 BCrypt 哈希（$2a$ / $2b$ / $2y$ 前缀）
     */
    private boolean isBcryptHash(String hash) {
        return hash.startsWith("$2a$") || hash.startsWith("$2b$") || hash.startsWith("$2y$");
    }
}
