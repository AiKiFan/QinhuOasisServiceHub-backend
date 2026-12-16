package com.qinhu.oasis.common.idempotent;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 幂等提交标记
 *
 * <p>标注在创建类接口的 Controller 方法上，配合 {@link IdempotentInterceptor} 使用：
 * 客户端需在请求头 {@code Idempotency-Key} 中携带一个唯一值（通常是进入页面时生成的 UUID），
 * 服务端以「用户 + 接口 + 该 Key」为维度做一次性的 {@code setIfAbsent}。</p>
 *
 * <p><b>为什么不只用时间窗口防重：</b>时间窗口只能挡住"同一秒内的连点"，
 * 无法区分「用户手抖点了两次」和「用户刷新后重新提交了一个合法的新请求」。
 * 幂等令牌把去重依据交给客户端，同一令牌只生效一次，语义更准确。</p>
 *
 * <p><b>为什么不缓存首次响应：</b>缓存响应体意味着要把任意返回类型序列化后回放，
 * 复杂度高且容易回放过期数据。这里选择"重复请求直接拒绝并提示"，由前端在提交中
 * 禁用按钮来避免用户看到这个提示——两者配合即可。</p>
 *
 * @author AiKiFan
 * @date 2026-12-16
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Idempotent {

    /**
     * 幂等键的最长保留时间（秒），默认 5 分钟
     *
     * <p>只需覆盖"用户可能重复提交"的时间范围即可。设得过长会占用 Redis 空间，
     * 过短则无法覆盖网络重试。</p>
     */
    long ttlSeconds() default 300L;
}