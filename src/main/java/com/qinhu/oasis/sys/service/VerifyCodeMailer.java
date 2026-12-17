package com.qinhu.oasis.sys.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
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

    public VerifyCodeMailer(
            @Value("${app.mail.from:}") String fromAddress,
            @Value("${app.mail.log-fallback-enabled:false}") boolean logFallbackEnabled,
            @Value("${spring.mail.host:}") String smtpHost,
            ObjectProvider<JavaMailSender> mailSenderProvider) {
        this.fromAddress = fromAddress;
        this.logFallbackEnabled = logFallbackEnabled;
        this.smtpHost = smtpHost;
        this.mailSenderProvider = mailSenderProvider;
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
                throw new com.qinhu.oasis.common.exception.BizException(
                        com.qinhu.oasis.common.result.ResultCode.SERVER_ERROR,
                        "邮件服务未配置，暂时无法发送验证码");
            }
            // 本地开发降级：验证码只写日志，便于自查
            log.warn("=== MAIL FALLBACK (SMTP not configured) ===");
            log.warn("To: {}", to);
            log.warn("Verification code: {}", code);
            log.warn("==========================================");
            return;
        }

        SimpleMailMessage message = new SimpleMailMessage();
        if (fromAddress != null && !fromAddress.isBlank()) {
            message.setFrom(fromAddress);
        }
        message.setTo(to);
        message.setSubject("【沁湖驿站】密码重置验证码");
        message.setText("您正在重置沁湖驿站账号密码。\n\n"
                + "验证码：" + code + "\n\n"
                + "验证码 5 分钟内有效，请勿泄露给他人。\n"
                + "如非本人操作，请忽略本邮件。");
        sender.send(message);
        log.info("Verification code email sent to {}", to);
    }
}