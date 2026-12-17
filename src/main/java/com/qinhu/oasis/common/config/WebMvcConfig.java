package com.qinhu.oasis.common.config;

import com.qinhu.oasis.common.i18n.I18nInterceptor;
import com.qinhu.oasis.common.idempotent.IdempotentInterceptor;
import com.qinhu.oasis.common.security.AuthInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Spring MVC 全局配置：注册拦截器链与跨域规则
 * <p>拦截器顺序：{@link I18nInterceptor}（先设 Locale）→ {@link AuthInterceptor}（再校验 Token）
 * → {@link IdempotentInterceptor}（最后做重复提交校验）</p>
 *
 * <p>幂等拦截器必须排在鉴权之后：它按用户维度拼 Redis key，依赖 {@link LoginUser} 已填充。</p>
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
@Configuration
@RequiredArgsConstructor
public class WebMvcConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;
    private final IdempotentInterceptor idempotentInterceptor;

    /**
     * 允许跨域的来源，逗号分隔；{@code *} 表示不限制。
     *
     * <p>默认放开是为了便于本地开发与答辩演示；生产环境应设为实际域名，
     * 避免任意站点都能调用本服务接口。见 {@code app.cors.allowed-origins}。</p>
     */
    @Value("${app.cors.allowed-origins:*}")
    private String[] allowedOrigins;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // i18n 拦截器先行，确保 Locale 在鉴权前已设置
        registry.addInterceptor(new I18nInterceptor())
                .addPathPatterns("/**");
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/**");
        // 幂等校验放在鉴权之后：需要 LoginUser 中的用户 ID 来拼 key
        registry.addInterceptor(idempotentInterceptor)
                .addPathPatterns("/**");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        // 认证走 Authorization 头而非 Cookie，因此不需要携带凭证。
        // 开启 allowCredentials 而无限制来源，等于允许任意站点携带用户凭证调用接口。
        registry.addMapping("/**")
                .allowedOriginPatterns(allowedOrigins)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(false)
                .maxAge(3600);
    }
}
