package com.qinhu.oasis.common.idempotent;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.i18n.LocaleContextHolder;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.security.LoginUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.web.method.HandlerMethod;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;

/**
 * 幂等提交拦截器测试
 *
 * <p>治理「连点/网络重试产生重复数据」问题：以「用户 + 接口 + 幂等键」为维度
 * 做一次性占位，占位失败即判定为重复提交。</p>
 *
 * @author AiKiFan
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("IdempotentInterceptor 幂等提交拦截")
class IdempotentInterceptorTest {

    private static final String URI = "/api/interpreter-orders";
    private static final String KEY = "abc-123-uuid";

    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private HttpServletRequest request;
    @Mock
    private HttpServletResponse response;

    private IdempotentInterceptor interceptor;
    private HandlerMethod annotatedHandler;
    private HandlerMethod plainHandler;
    /** request attribute 的真实存储，模拟容器的行为 */
    private Map<String, Object> attributes;

    @BeforeEach
    void setUp() throws NoSuchMethodException {
        ResourceBundleMessageSource messageSource = new ResourceBundleMessageSource();
        messageSource.setBasename("i18n/messages");
        messageSource.setDefaultEncoding("UTF-8");
        interceptor = new IdempotentInterceptor(stringRedisTemplate, new I18nUtil(messageSource));
        annotatedHandler = new HandlerMethod(new AnnotatedStub(), "create");
        plainHandler = new HandlerMethod(new PlainStub(), "create");

        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(request.getMethod()).thenReturn("POST");
        lenient().when(request.getRequestURI()).thenReturn(URI);
        lenient().when(request.getHeader(IdempotentInterceptor.HEADER_NAME)).thenReturn(KEY);
        lenient().when(response.getStatus()).thenReturn(200);

        // 让 request 的 attribute 真正可读写：拦截器在 preHandle 存 key、
        // 在 afterCompletion 取出释放，用 mock 默认行为会丢掉这个状态
        attributes = new HashMap<>();
        lenient().doAnswer(inv -> {
            attributes.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(request).setAttribute(anyString(), any());
        lenient().when(request.getAttribute(anyString()))
                .thenAnswer(inv -> attributes.get(inv.getArgument(0)));

        LoginUser.set(42L, 0);
    }

    @AfterEach
    void tearDown() {
        LocaleContextHolder.clear();
        LoginUser.clear();
    }

    /** 承载 @Idempotent 的替身 */
    static class AnnotatedStub {
        @Idempotent
        public void create() {
            // 注解载体
        }
    }

    /** 不含注解的替身 */
    static class PlainStub {
        public void create() {
            // 无注解
        }
    }

    @Nested
    @DisplayName("放行场景")
    class Allow {

        @Test
        @DisplayName("首次请求占位成功，放行")
        void firstRequestPasses() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(true);

            boolean result = interceptor.preHandle(request, response, annotatedHandler);

            assertThat(result).isTrue();
        }

        @Test
        @DisplayName("未标注 @Idempotent 的方法直接放行，不访问 Redis")
        void plainMethodBypasses() {
            boolean result = interceptor.preHandle(request, response, plainHandler);

            assertThat(result).isTrue();
            verify(stringRedisTemplate, never()).opsForValue();
        }

        @Test
        @DisplayName("非 Controller 方法（如静态资源）直接放行")
        void nonHandlerMethodBypasses() {
            boolean result = interceptor.preHandle(request, response, new Object());

            assertThat(result).isTrue();
        }

        @Test
        @DisplayName("未携带幂等键时放行，交由数据库唯一约束兜底")
        void missingHeaderPasses() {
            when(request.getHeader(IdempotentInterceptor.HEADER_NAME)).thenReturn(null);

            boolean result = interceptor.preHandle(request, response, annotatedHandler);

            assertThat(result).isTrue();
            verify(stringRedisTemplate, never()).opsForValue();
        }

        @Test
        @DisplayName("幂等键为空白字符串时同样放行")
        void blankHeaderPasses() {
            when(request.getHeader(IdempotentInterceptor.HEADER_NAME)).thenReturn("   ");

            boolean result = interceptor.preHandle(request, response, annotatedHandler);

            assertThat(result).isTrue();
        }
    }

    @Nested
    @DisplayName("拦截场景")
    class Block {

        @Test
        @DisplayName("占位失败（键已存在）判定为重复提交并抛异常")
        void duplicateSubmitRejected() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(false);

            assertThatThrownBy(() -> interceptor.preHandle(request, response, annotatedHandler))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.DUPLICATE_SUBMIT);
        }

        @Test
        @DisplayName("Redis 返回 null（连接异常）按重复处理，保守拒绝")
        void nullResultTreatedAsDuplicate() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(null);

            assertThatThrownBy(() -> interceptor.preHandle(request, response, annotatedHandler))
                    .isInstanceOf(BizException.class);
        }

        @Test
        @DisplayName("超长幂等键被拒绝，避免污染 Redis")
        void overlongKeyRejected() {
            when(request.getHeader(IdempotentInterceptor.HEADER_NAME)).thenReturn("x".repeat(65));
            LocaleContextHolder.set(Locale.US);

            assertThatThrownBy(() -> interceptor.preHandle(request, response, annotatedHandler))
                    .isInstanceOf(BizException.class)
                    .hasMessageContaining("64")
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.IDEMPOTENT_KEY_INVALID);

            verify(stringRedisTemplate, never()).opsForValue();
        }
    }

    @Nested
    @DisplayName("键的构造")
    class KeyBuilding {

        @Test
        @DisplayName("已登录时按用户维度拼键，不使用 IP")
        void keyUsesUserIdWhenLoggedIn() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(true);

            interceptor.preHandle(request, response, annotatedHandler);

            verify(valueOperations).setIfAbsent(
                    eq("idem:u:42:POST:" + URI + ":" + KEY), eq("1"), eq(300L), eq(TimeUnit.SECONDS));
        }

        @Test
        @DisplayName("未登录时退回 IP 维度，匿名接口仍可去重")
        void keyFallsBackToIpWhenAnonymous() {
            LoginUser.clear();
            when(request.getRemoteAddr()).thenReturn("192.168.1.9");
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(true);

            interceptor.preHandle(request, response, annotatedHandler);

            verify(valueOperations).setIfAbsent(
                    eq("idem:ip:192.168.1.9:POST:" + URI + ":" + KEY), eq("1"), eq(300L), eq(TimeUnit.SECONDS));
        }

        @Test
        @DisplayName("不同用户使用同一幂等键互不影响")
        void differentUsersDoNotCollide() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(true);

            interceptor.preHandle(request, response, annotatedHandler);
            LoginUser.clear();
            LoginUser.set(99L, 0);
            interceptor.preHandle(request, response, annotatedHandler);

            verify(valueOperations).setIfAbsent(
                    eq("idem:u:42:POST:" + URI + ":" + KEY), anyString(), anyLong(), any(TimeUnit.class));
            verify(valueOperations).setIfAbsent(
                    eq("idem:u:99:POST:" + URI + ":" + KEY), anyString(), anyLong(), any(TimeUnit.class));
        }
    }

    @Nested
    @DisplayName("请求结束后的键释放")
    class ReleaseOnFailure {

        @Test
        @DisplayName("请求抛出异常时释放幂等键，允许用户修正后重试")
        void releasedWhenExceptionThrown() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(true);
            interceptor.preHandle(request, response, annotatedHandler);

            interceptor.afterCompletion(request, response, annotatedHandler,
                    new BizException(ResultCode.PARAM_ERROR, "参数错误"));

            verify(stringRedisTemplate).delete("idem:u:42:POST:" + URI + ":" + KEY);
        }

        @Test
        @DisplayName("响应非 2xx 时释放幂等键")
        void releasedWhenStatusNot2xx() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(true);
            interceptor.preHandle(request, response, annotatedHandler);
            when(response.getStatus()).thenReturn(500);

            interceptor.afterCompletion(request, response, annotatedHandler, null);

            verify(stringRedisTemplate).delete("idem:u:42:POST:" + URI + ":" + KEY);
        }

        @Test
        @DisplayName("请求成功时不释放，保留至 TTL 过期以挡住重放")
        void keptWhenSuccessful() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(true);
            interceptor.preHandle(request, response, annotatedHandler);

            interceptor.afterCompletion(request, response, annotatedHandler, null);

            verify(stringRedisTemplate, never()).delete(anyString());
        }

        @Test
        @DisplayName("业务失败标记置位时释放幂等键（HTTP 仍是 200 的情况）")
        void releasedWhenFailureMarked() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(true);
            interceptor.preHandle(request, response, annotatedHandler);

            // 模拟 GlobalExceptionHandler 把业务异常转成 HTTP 200 并打上失败标记
            when(response.getStatus()).thenReturn(200);
            attributes.put(IdempotentInterceptor.ATTR_FAILED, Boolean.TRUE);

            interceptor.afterCompletion(request, response, annotatedHandler, null);

            verify(stringRedisTemplate).delete("idem:u:42:POST:" + URI + ":" + KEY);
        }

        @Test
        @DisplayName("未置失败标记且 HTTP 200 时才保留键")
        void keptOnlyWhenGenuinelySuccessful() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(true);
            interceptor.preHandle(request, response, annotatedHandler);

            interceptor.afterCompletion(request, response, annotatedHandler, null);

            verify(stringRedisTemplate, never()).delete(anyString());
        }

        @Test
        @DisplayName("未占用过键的请求（如未带幂等键）结束时不做删除")
        void nothingToReleaseWhenNotAcquired() {
            when(request.getHeader(IdempotentInterceptor.HEADER_NAME)).thenReturn(null);
            interceptor.preHandle(request, response, annotatedHandler);

            interceptor.afterCompletion(request, response, annotatedHandler, null);

            verify(stringRedisTemplate, never()).delete(anyString());
        }
    }
}