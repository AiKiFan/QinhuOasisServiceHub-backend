package com.qinhu.oasis.sys.service;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * 验证码邮件发送器
 *
 * <p>提供「配置了 SMTP 就真发，没配置就打到日志」的降级能力。这样做的原因：</p>
 * <ul>
 *   <li>开发者本地往往没有 SMTP 凭据，但需要跑通找回密码流程</li>
 *   <li>测试环境不应真的往外发信</li>
 * </ul>
 *
 * <p><b>降级到日志时必须显式开启</b>（{@code app.mail.log-fallback-enabled=true}），
 * 默认关闭。否则生产环境一旦 SMTP 配置漏了，验证码会静默打进日志——
 * 那等于把重置密码的能力暴露给任何能看日志的人。</p>
 *
 * @author AiKiFan
 * @date 2026-12-17
 */
@Slf4j
@Component
public class VerifyCodeMailer {

    private final String fromAddress;
    /**
     * SMTP 登录账号，作为发件人地址的兜底。
     *
     * <p>不填 {@code app.mail.from} 时必须回退到这里，而不能任由 JavaMail 使用
     * 系统默认地址：QQ / 163 等邮箱要求发件人与授权账号一致，
     * 否则报 {@code 501 Mail from address must be same as authorization user}。</p>
     */
    private final String smtpUsername;
    private final boolean logFallbackEnabled;
    /**
     * SMTP 主机。
     *
     * <p><b>不能只靠 {@code JavaMailSender} bean 是否存在来判断是否配好 SMTP：</b>
     * 只要引入 starter-mail，即使 {@code spring.mail.host} 是空串，
     * 自动配置依然会创建该 bean，于是"未配置"被误判成"已配置"，
     * 发信时抛 Authentication failed。</p>
     */
    private final String smtpHost;
    /** JavaMailSender 只在配置了 spring.mail.host 时才有意义 */
    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final I18nUtil i18nUtil;

    public VerifyCodeMailer(
            @Value("${app.mail.from:}") String fromAddress,
            @Value("${app.mail.log-fallback-enabled:false}") boolean logFallbackEnabled,
            @Value("${spring.mail.host:}") String smtpHost,
            @Value("${spring.mail.username:}") String smtpUsername,
            ObjectProvider<JavaMailSender> mailSenderProvider,
            I18nUtil i18nUtil) {
        this.fromAddress = fromAddress;
        this.logFallbackEnabled = logFallbackEnabled;
        this.smtpHost = smtpHost;
        this.smtpUsername = smtpUsername;
        this.mailSenderProvider = mailSenderProvider;
        this.i18nUtil = i18nUtil;
    }

    /**
     * 发送验证码邮件
     *
     * @param to   收件邮箱
     * @param code 验证码
     * @throws com.qinhu.oasis.common.exception.BizException 既无邮件通道也未开启日志降级时
     */
    public void sendVerifyCode(String to, String code) {
        boolean smtpConfigured = smtpHost != null && !smtpHost.isBlank();
        JavaMailSender sender = smtpConfigured ? mailSenderProvider.getIfAvailable() : null;

        if (sender == null) {
            if (!logFallbackEnabled) {
                log.error("No SMTP configured and log fallback disabled; cannot send verification code. "
                        + "Configure spring.mail.* or set app.mail.log-fallback-enabled=true for local dev.");
                throw new BizException(ResultCode.SERVER_ERROR, i18nUtil.msg("verify.code.not.configured"));
            }
            // 本地开发降级：验证码只写日志，便于自查
            log.warn("=== MAIL FALLBACK (SMTP not configured) ===");
            log.warn("To: {}", maskEmail(to));
            log.warn("Verification code: {}", code);
            log.warn("==========================================");
            return;
        }

        SimpleMailMessage message = new SimpleMailMessage();
        String resolvedFrom = resolveFromAddress();
        if (resolvedFrom != null) {
            message.setFrom(resolvedFrom);
        }
        message.setTo(to);
        message.setSubject(i18nUtil.msg("verify.code.email.subject"));
        message.setText(i18nUtil.msg("verify.code.email.body", code));
        try {
            sender.send(message);
        } catch (MailException e) {
            // 邮件服务商返回的 550 / 认证失败等原始异常仅写入服务端日志，避免泄露内部细节
            log.error("Failed to send verification code email to {}", maskEmail(to), e);
            throw new BizException(ResultCode.SERVER_ERROR, i18nUtil.msg("verify.code.send.failed"));
        }
        log.info("Verification code email sent to {}", maskEmail(to));
    }

    /** 日志脱敏邮箱，避免完整地址进入日志 */
    private String maskEmail(String email) {
        if (email == null) {
            return null;
        }
        int at = email.indexOf('@');
        if (at <= 1) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }

    /**
     * 解析发件人地址。
     *
     * <p>优先用 {@code app.mail.from}；未配置时回退到 SMTP 登录账号，
     * 与 {@code application.yml} 中的注释保持一致。两者都为空则返回 {@code null}，
     * 此时不设置发件人——但这是需要警惕的状态：多数邮箱服务会拒绝
     * 发件人与授权账号不一致的邮件。</p>
     */
    private String resolveFromAddress() {
        if (fromAddress != null && !fromAddress.isBlank()) {
            return fromAddress.trim();
        }
        if (smtpUsername != null && !smtpUsername.isBlank()) {
            return smtpUsername.trim();
        }
        return null;
    }
}