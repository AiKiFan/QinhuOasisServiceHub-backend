package com.qinhu.oasis.common.security;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.sys.entity.SysUser;
import com.qinhu.oasis.sys.mapper.SysUserMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.impl.DefaultClaims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 鉴权拦截器测试
 *
 * <p>回归一个真实踩到的死循环：拦截器对所有路径生效，而前端每次请求都会带上本地 Token。
 * 一旦 Token 过期，连登录接口都被拦下并提示「凭证已过期」，用户既进不去也重新登录不了。
 * 因此过期与损坏的 Token 必须降级为未登录，而不是直接报错。</p>
 *
 * @author AiKiFan
 */
@DisplayName("AuthInterceptor 鉴权与失效处理")
class AuthInterceptorTest {

    private static final Long USER_ID = 27L;
    private static final Integer ROLE = 1;

    private final JwtUtil jwtUtil = mock(JwtUtil.class);
    private final I18nUtil i18nUtil = mock(I18nUtil.class);
    private final SysUserMapper sysUserMapper = mock(SysUserMapper.class);
    private final AuthInterceptor interceptor = new AuthInterceptor(jwtUtil, i18nUtil, sysUserMapper);

    @AfterEach
    void tearDown() {
        LoginUser.clear();
    }

    private HttpServletRequest requestWithToken(String token) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn(token == null ? null : "Bearer " + token);
        return request;
    }

    private HttpServletResponse response() {
        return mock(HttpServletResponse.class);
    }

    private Claims claimsWithVersion(Integer version) {
        Map<String, Object> body = new HashMap<>();
        body.put("sub", String.valueOf(USER_ID));
        body.put("role", ROLE);
        if (version != null) {
            body.put("ver", version);
        }
        return new DefaultClaims(body);
    }

    private SysUser user(int status, int tokenVersion) {
        SysUser user = new SysUser();
        user.setId(USER_ID);
        user.setStatus(status);
        user.setDeleted(0);
        user.setTokenVersion(tokenVersion);
        return user;
    }

    @Test
    @DisplayName("无 Token：放行且不设置登录用户")
    void noTokenAllowsAnonymous() {
        boolean pass = interceptor.preHandle(requestWithToken(null), response(), new Object());

        assertThat(pass).isTrue();
        assertThat(LoginUser.getUserId()).isNull();
    }

    @Test
    @DisplayName("有效 Token：放行并写入登录用户")
    void validTokenPopulatesLoginUser() {
        when(jwtUtil.parseToken(anyString())).thenReturn(claimsWithVersion(0));
        when(jwtUtil.isTokenVersionValid(any(), any())).thenReturn(true);
        when(sysUserMapper.selectById(USER_ID)).thenReturn(user(1, 0));

        boolean pass = interceptor.preHandle(requestWithToken("valid"), response(), new Object());

        assertThat(pass).isTrue();
        assertThat(LoginUser.getUserId()).isEqualTo(USER_ID);
        assertThat(LoginUser.getRole()).isEqualTo(ROLE);
    }

    @Test
    @DisplayName("回归：过期 Token 不得阻断请求，避免登录接口被旧 Token 拦死")
    void expiredTokenDoesNotBlockRequest() {
        ExpiredJwtException expired = new ExpiredJwtException(null, new DefaultClaims(new HashMap<>()), "expired");
        when(jwtUtil.parseToken(anyString())).thenThrow(expired);

        boolean pass = interceptor.preHandle(requestWithToken("expired"), response(), new Object());

        // 关键断言：放行，且当作未登录
        assertThat(pass).isTrue();
        assertThat(LoginUser.getUserId()).isNull();
    }

    @Test
    @DisplayName("签名错误或格式损坏的 Token：同样降级为未登录")
    void malformedTokenDoesNotBlockRequest() {
        when(jwtUtil.parseToken(anyString())).thenThrow(new JwtException("bad signature"));

        boolean pass = interceptor.preHandle(requestWithToken("broken"), response(), new Object());

        assertThat(pass).isTrue();
        assertThat(LoginUser.getUserId()).isNull();
    }

    @Test
    @DisplayName("回归：过期 Token 不应抛 BusinessException（前端会误以为需要重新登录却又不清理）")
    void expiredTokenThrowsNothing() {
        ExpiredJwtException expired = new ExpiredJwtException(null, new DefaultClaims(new HashMap<>()), "expired");
        when(jwtUtil.parseToken(anyString())).thenThrow(expired);

        assertThatCode(() -> interceptor.preHandle(requestWithToken("expired"), response(), new Object()))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("令牌版本不匹配：仍然明确拒绝，说明密码已变更")
    void versionMismatchStillRejected() {
        when(jwtUtil.parseToken(anyString())).thenReturn(claimsWithVersion(0));
        when(jwtUtil.isTokenVersionValid(any(), any())).thenReturn(false);
        when(sysUserMapper.selectById(USER_ID)).thenReturn(user(1, 3));

        assertThatThrownBy(() -> interceptor.preHandle(requestWithToken("old"), response(), new Object()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.TOKEN_INVALID);
    }

    @Test
    @DisplayName("账号被禁用：明确拒绝，不用静默降级掩盖安全事件")
    void disabledUserRejected() {
        when(jwtUtil.parseToken(anyString())).thenReturn(claimsWithVersion(0));
        when(sysUserMapper.selectById(USER_ID)).thenReturn(user(0, 0));

        assertThatThrownBy(() -> interceptor.preHandle(requestWithToken("valid"), response(), new Object()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.USER_DISABLED);
    }

    @Test
    @DisplayName("Token 属于已删除账号：明确拒绝")
    void deletedUserRejected() {
        when(jwtUtil.parseToken(anyString())).thenReturn(claimsWithVersion(0));
        SysUser deleted = user(1, 0);
        deleted.setDeleted(1);
        when(sysUserMapper.selectById(USER_ID)).thenReturn(deleted);

        assertThatThrownBy(() -> interceptor.preHandle(requestWithToken("valid"), response(), new Object()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.TOKEN_INVALID);
    }

    @Test
    @DisplayName("过期 Token 不会去查库，避免无谓开销")
    void expiredTokenSkipsUserQuery() {
        ExpiredJwtException expired = new ExpiredJwtException(null, new DefaultClaims(new HashMap<>()), "expired");
        when(jwtUtil.parseToken(anyString())).thenThrow(expired);

        interceptor.preHandle(requestWithToken("expired"), response(), new Object());

        verify(sysUserMapper, never()).selectById(any());
    }
}