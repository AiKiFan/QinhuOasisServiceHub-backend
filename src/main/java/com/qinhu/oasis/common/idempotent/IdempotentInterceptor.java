package com.qinhu.oasis.common.idempotent;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.security.LoginUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.concurrent.TimeUnit;

/**
 * 幂等提交拦截器
 *
 * <p>拦截标注了 {@link Idempotent} 的方法，以
 * {@code idem:{用户ID}:{HTTP方法}:{请求路径}:{幂等键}} 为 Redis key 做一次性占位。
 * 占位成功的请求继续执行，占位失败的请求视为重复提交并拒绝。</p>
 *
 * <p><b>请求失败时会释放幂等键</b>，这一点很关键：若用户填错校验字段被拒绝，
 * 修正后重试必须能够成功。只有真正执行成功的请求才让该键保留到自然过期。</p>
 *
 * <p><b>为什么按用户维度拼 key：</b>匿名接口（如投诉建议）用 IP 兜底，
 * 否则不同用户恰好生成相同 key 时会互相干扰。</p>
 *
 * @author AiKiFan
 * @date 2026-12-16
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IdempotentInterceptor implements HandlerInterceptor {

    /** 幂等键前缀 */
    private static final String KEY_PREFIX = "idem:";
    /** 客户端传递幂等键的请求头 */
    public static final String HEADER_NAME = "Idempotency-Key";
    /** 幂等键最大长度，防止超长 key 污染 Redis */
    private static final int MAX_KEY_LENGTH = 64;
    /** 请求属性名：记录本次请求实际占用的 Redis key，供 afterCompletion 释放 */
    private static final String ATTR_REDIS_KEY = "IDEMPOTENT_REDIS_KEY";
    /**
     * 请求属性名：标记本次业务处理已失败
     *
     * <p>必须显式标记而不能只看 HTTP 状态码：本项目的
     * {@code GlobalExceptionHandler} 把业务异常统一切成 <b>HTTP 200 + 业务错误码</b>，
     * 响应状态永远是 200，拦截器仅凭状态码无法区分成功与失败。</p>
     */
    public static final String ATTR_FAILED = "IDEMPOTENT_REQUEST_FAILED";

    private final StringRedisTemplate stringRedisTemplate;
    private final I18nUtil i18nUtil;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }
        Idempotent annotation = handlerMethod.getMethodAnnotation(Idempotent.class);
        if (annotation == null) {
            return true;
        }

        String idempotencyKey = request.getHeader(HEADER_NAME);
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            // 未携带幂等键：不阻断请求，交由数据库唯一约束兜底。
            // 若在此处强制要求，会破坏尚未升级的客户端（包括小程序旧版本）。
            log.debug("Idempotency-Key header absent, skip idempotent check: uri={}", request.getRequestURI());
            return true;
        }
        if (idempotencyKey.length() > MAX_KEY_LENGTH) {
            throw new BizException(ResultCode.IDEMPOTENT_KEY_INVALID,
                    i18nUtil.msg("common.idempotent.key.too.long", MAX_KEY_LENGTH));
        }

        String redisKey = buildKey(request, idempotencyKey);
        Boolean acquired = stringRedisTemplate.opsForValue()
                .setIfAbsent(redisKey, "1", annotation.ttlSeconds(), TimeUnit.SECONDS);

        if (!Boolean.TRUE.equals(acquired)) {
            log.warn("Duplicate submission blocked: key={}", redisKey);
            throw new BizException(ResultCode.DUPLICATE_SUBMIT, i18nUtil.msg(ResultCode.DUPLICATE_SUBMIT));
        }

        // 记录 key，便于请求失败时释放
        request.setAttribute(ATTR_REDIS_KEY, redisKey);
        return true;
    }

    /**
     * 请求处理完成后释放幂等键
     *
     * <p>判断"失败"有三个来源，任一成立即释放：</p>
     * <ul>
     *   <li>拦截器链抛了异常（{@code ex != null}）</li>
     *   <li>HTTP 状态非 2xx（网关/容器层出错）</li>
     *   <li>{@link #ATTR_FAILED} 被置位——业务异常经 {@code GlobalExceptionHandler}
     *       转换后 HTTP 仍是 200，只能靠这个标记识别</li>
     * </ul>
     *
     * <p>失败时释放的意义：用户填错参数被拒后，修正再提交必须能成功。
     * 若失败也保留键，用户会被自己的第一次错误卡住 5 分钟。</p>
     */
    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        String redisKey = (String) request.getAttribute(ATTR_REDIS_KEY);
        if (redisKey == null) {
            return;
        }
        boolean markedFailed = Boolean.TRUE.equals(request.getAttribute(ATTR_FAILED));
        boolean failed = ex != null
                || markedFailed
                || response.getStatus() < 200
                || response.getStatus() >= 300;
        if (failed) {
            stringRedisTemplate.delete(redisKey);
            log.debug("Idempotent key released after failure: key={}", redisKey);
        }
    }

    /**
     * 构造 Redis 幂等键
     * <p>user 维度优先；未登录时退回 IP，避免匿名接口无法区分来源。</p>
     */
    private String buildKey(HttpServletRequest request, String idempotencyKey) {
        Long userId = LoginUser.getUserId();
        String subject = userId != null ? "u:" + userId : "ip:" + resolveClientIp(request);
        return KEY_PREFIX + subject + ":" + request.getMethod() + ":" + request.getRequestURI()
                + ":" + idempotencyKey.trim();
    }

    private String resolveClientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip != null && !ip.isBlank() && !"unknown".equalsIgnoreCase(ip)) {
            return ip.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank() && !"unknown".equalsIgnoreCase(realIp)) {
            return realIp;
        }
        return request.getRemoteAddr();
    }
}