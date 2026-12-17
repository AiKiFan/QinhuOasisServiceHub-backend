package com.qinhu.oasis.sys.service;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.result.ResultCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.concurrent.TimeUnit;

/**
 * 邮箱验证码管理器
 *
 * <p>用于找回密码。验证码存 Redis，带过期时间与多维度的限流，防止被暴力猜解
 * 或当作免费发信通道滥用。</p>
 *
 * <h3>为什么需要三类 key</h3>
 * <ul>
 *   <li><b>验证码本身</b>：{@code verify:code:{scene}:{email}}，5 分钟有效</li>
 *   <li><b>发送冷却</b>：{@code verify:cooldown:{scene}:{email}}，60 秒内禁止重发，
 *       否则攻击者可让受害者邮箱被大量验证码淹没（邮件炸弹）</li>
 *   <li><b>错误次数</b>：{@code verify:attempt:{scene}:{email}}，最多 5 次，
 *       超限作废当前验证码。6 位数字码有 100 万种可能，不限次数就能枚举出来</li>
 * </ul>
 *
 * <p><b>为什么用 SecureRandom 而不是 Random：</b>后者是可预测的伪随机，
 * 攻击者拿到一个验证码后能推算后续值。</p>
 *
 * @author AiKiFan
 * @date 2026-12-17
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EmailVerifyCodeService {

    /** 验证码有效期 */
    private static final long CODE_TTL_SECONDS = 300L;
    /** 重发冷却时间 */
    private static final long COOLDOWN_SECONDS = 60L;
    /** 单个验证码允许的最大尝试次数 */
    private static final int MAX_ATTEMPTS = 5;
    /** 验证码位数 */
    private static final int CODE_LENGTH = 6;

    private static final String CODE_KEY = "verify:code:";
    private static final String COOLDOWN_KEY = "verify:cooldown:";
    private static final String ATTEMPT_KEY = "verify:attempt:";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final StringRedisTemplate stringRedisTemplate;

    /**
     * 生成并存下一个新验证码
     *
     * @param scene 业务场景（如 {@code reset-password}），区分不同用途的验证码
     * @param email 目标邮箱，统一转小写避免大小写绕过
     * @return 6 位数字验证码
     * @throws BizException 冷却期内重复请求
     */
    public String issueCode(String scene, String email) {
        String normalized = normalize(email);

        Boolean cooling = stringRedisTemplate.hasKey(COOLDOWN_KEY + scene + ":" + normalized);
        if (Boolean.TRUE.equals(cooling)) {
            throw new BizException(ResultCode.VERIFY_CODE_TOO_FREQUENT,
                    "验证码发送过于频繁，请稍后再试");
        }

        String code = randomCode();
        stringRedisTemplate.opsForValue()
                .set(CODE_KEY + scene + ":" + normalized, code, CODE_TTL_SECONDS, TimeUnit.SECONDS);
        // 新验证码重置尝试计数，否则上一次的失败次数会连累这一次
        stringRedisTemplate.delete(ATTEMPT_KEY + scene + ":" + normalized);
        stringRedisTemplate.opsForValue()
                .set(COOLDOWN_KEY + scene + ":" + normalized, "1", COOLDOWN_SECONDS, TimeUnit.SECONDS);

        log.info("Verification code issued: scene={}, email={}", scene, maskEmail(normalized));
        return code;
    }

    /**
     * 校验验证码，校验通过后立即失效
     *
     * <p>验证码一次性使用：成功后删除，防止同一码被重复提交。</p>
     *
     * @param scene 业务场景
     * @param email 目标邮箱
     * @param code  用户提交的验证码
     * @throws BizException 验证码不存在、已过期、错误次数超限或不匹配
     */
    public void verifyCode(String scene, String email, String code) {
        String normalized = normalize(email);
        String codeKey = CODE_KEY + scene + ":" + normalized;
        String attemptKey = ATTEMPT_KEY + scene + ":" + normalized;

        String stored = stringRedisTemplate.opsForValue().get(codeKey);
        if (stored == null) {
            throw new BizException(ResultCode.VERIFY_CODE_INVALID, "验证码已过期，请重新获取");
        }

        // 错误次数超限：直接作废验证码，防止继续尝试
        int attempts = readAttempts(attemptKey);
        if (attempts >= MAX_ATTEMPTS) {
            stringRedisTemplate.delete(codeKey);
            stringRedisTemplate.delete(attemptKey);
            throw new BizException(ResultCode.VERIFY_CODE_INVALID,
                    "验证码错误次数过多，请重新获取");
        }

        if (code == null || !stored.equals(code.trim())) {
            incrementAttempts(attemptKey);
            throw new BizException(ResultCode.VERIFY_CODE_INVALID, "验证码不正确");
        }

        // 校验通过：一次性消费掉
        stringRedisTemplate.delete(codeKey);
        stringRedisTemplate.delete(attemptKey);
    }

    /**
     * 清除指定场景下某邮箱的验证码与计数
     *
     * <p>密码重置成功后调用，避免残留的验证码被二次利用。</p>
     */
    public void clear(String scene, String email) {
        String normalized = normalize(email);
        stringRedisTemplate.delete(CODE_KEY + scene + ":" + normalized);
        stringRedisTemplate.delete(ATTEMPT_KEY + scene + ":" + normalized);
    }

    // ───────────── 私有辅助方法 ─────────────

    private String randomCode() {
        StringBuilder sb = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            sb.append(RANDOM.nextInt(10));
        }
        return sb.toString();
    }

    private int readAttempts(String key) {
        String raw = stringRedisTemplate.opsForValue().get(key);
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            log.warn("Malformed attempt counter, treating as 0: key={}", key);
            return 0;
        }
    }

    private void incrementAttempts(String key) {
        Long count = stringRedisTemplate.opsForValue().increment(key);
        if (count != null && count == 1L) {
            // 与验证码同寿命，避免计数永久残留
            stringRedisTemplate.expire(key, CODE_TTL_SECONDS, TimeUnit.SECONDS);
        }
    }

    private String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase();
    }

    /** 日志脱敏：a***@example.com，避免验证码相关日志泄露完整邮箱 */
    private String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) {
            return "***" + (at >= 0 ? email.substring(at) : "");
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}