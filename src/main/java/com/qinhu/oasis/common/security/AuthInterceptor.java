package com.qinhu.oasis.common.security;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.sys.entity.SysUser;
import com.qinhu.oasis.sys.mapper.SysUserMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * JWT 鉴权拦截器，解析 Authorization Header 中的 Bearer Token
 * <ul>
 *   <li>Token 有效：写入 {@link LoginUser}，允许继续请求</li>
 *   <li>Token 过期或损坏：按未登录处理，不阻断请求</li>
 *   <li>Token 缺失：允许匿名访问，具体权限由业务层控制</li>
 * </ul>
 *
 * <p><b>为什么过期 Token 不直接报错：</b>本拦截器对所有路径生效，其中包含登录、注册、
 * 找回密码等公开接口。若过期 Token 直接抛异常，客户端只要还留着那条旧 Token，
 * 连登录请求都会被拦下——用户会陷入「登不进去且无法重新登录」的死循环。
 * 因此这里统一降级为未登录：公开接口照常可用，需要登录的接口由业务层
 * 抛出 {@code UNAUTHORIZED}，前端据此清理本地登录态并引导重新登录。</p>
 *
 * <p>账号被禁用与令牌版本不匹配仍明确报错：前者是安全事件，后者说明密码已变更，
 * 都需要让客户端立刻丢弃 Token，静默降级反而会掩盖问题。</p>
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    private final JwtUtil jwtUtil;
    private final I18nUtil i18nUtil;
    private final SysUserMapper sysUserMapper;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String authHeader = request.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            // 无 Token，允许匿名访问
            return true;
        }
        String token = authHeader.substring(7).trim();
        try {
            Claims claims = jwtUtil.parseToken(token);
            Long userId = Long.valueOf(claims.getSubject());
            Integer role = claims.get("role", Integer.class);
            verifyTokenVersion(userId, claims);
            LoginUser.set(userId, role);
        } catch (ExpiredJwtException e) {
            // 过期的 Token 视为未登录，而不是拦住请求
            log.debug("Expired token presented, treating request as anonymous");
        } catch (BizException e) {
            // 账号被禁用、令牌版本不匹配等安全事件：明确告知，不用静默降级掩盖
            throw e;
        } catch (Exception e) {
            // 签名错误、格式损坏等：同样按未登录处理
            log.debug("Invalid token presented, treating request as anonymous");
        }
        return true;
    }

    /**
     * 校验 Token 的令牌版本与用户当前状态
     *
     * <p>用户改密、改角色或被禁用时 {@code sys_user.token_version} 自增，
     * 旧 Token 的 {@code ver} 便不再匹配，从而立即失效，不必等其自然过期。</p>
     *
     * <p>此处会额外查询一次用户，用于取得当前版本与账号状态。改了令牌版本却不校验，
     * 等于没改，因此这次查询是必要的代价。</p>
     *
     * @param userId Token 中的用户 ID
     * @param claims 已解析的 Token 载荷
     * @throws BizException 用户不存在、被禁用或版本不匹配时
     */
    private void verifyTokenVersion(Long userId, Claims claims) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null || (user.getDeleted() != null && user.getDeleted() == 1)) {
            throw new BizException(ResultCode.TOKEN_INVALID, i18nUtil.msg(ResultCode.TOKEN_INVALID));
        }
        if (user.getStatus() != null && user.getStatus() == 0) {
            // 账号已被禁用，旧 Token 不应继续可用
            throw new BizException(ResultCode.USER_DISABLED, i18nUtil.msg(ResultCode.USER_DISABLED));
        }
        if (!jwtUtil.isTokenVersionValid(claims, user.getTokenVersion())) {
            throw new BizException(ResultCode.TOKEN_INVALID, i18nUtil.msg(ResultCode.TOKEN_INVALID));
        }
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        // 请求结束清除 ThreadLocal，防止内存泄漏
        LoginUser.clear();
    }
}
