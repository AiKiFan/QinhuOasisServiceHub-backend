package com.qinhu.oasis.sys.service;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.i18n.LocaleContextHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证码邮件发送器测试
 *
 * <p>重点回归两个真实踩到的缺陷：</p>
 * <ol>
 *   <li>引入 starter-mail 后，即使 {@code spring.mail.host} 是空串，自动配置仍会创建
 *       {@link JavaMailSender} bean。若只判断 bean 是否存在，就会把"未配置 SMTP"
 *       误判为"已配置"，发信时抛 Authentication failed，本地开发完全走不通。</li>
 *   <li>不填 {@code app.mail.from} 时若不给邮件设置发件人，JavaMail 会使用系统默认地址，
 *       QQ / 163 等邮箱随即拒绝：{@code 501 Mail from address must be same as
 *       authorization user}。必须回退到 SMTP 登录账号。</li>
 * </ol>
 *
 * @author AiKiFan
 */
@DisplayName("VerifyCodeMailer 邮件发送与降级")
class VerifyCodeMailerTest {

    private static final String TO = "user@example.com";
    private static final String CODE = "123456";
    private static final String HOST = "smtp.example.com";
    private static final String USER = "sender@example.com";

    @AfterEach
    void tearDown() {
        LocaleContextHolder.clear();
    }

    private I18nUtil realI18n() {
        ResourceBundleMessageSource messageSource = new ResourceBundleMessageSource();
        messageSource.setBasename("i18n/messages");
        messageSource.setDefaultEncoding("UTF-8");
        return new I18nUtil(messageSource);
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<JavaMailSender> providerOf(JavaMailSender sender) {
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        return provider;
    }

    /** 捕获实际发出的邮件，用于断言发件人 */
    private SimpleMailMessage captureSent(JavaMailSender sender) {
        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender).send(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("SMTP 已配置：真正调用发送")
    void sendsWhenSmtpConfigured() {
        JavaMailSender sender = mock(JavaMailSender.class);
        VerifyCodeMailer mailer = new VerifyCodeMailer(
                "noreply@example.com", false, HOST, USER, providerOf(sender), realI18n());

        mailer.sendVerifyCode(TO, CODE);

        verify(sender).send(any(SimpleMailMessage.class));
    }

    @Test
    @DisplayName("SMTP 未配置但开启日志降级：不抛异常、不尝试发送")
    void logFallbackWhenNoSmtp() {
        JavaMailSender sender = mock(JavaMailSender.class);
        VerifyCodeMailer mailer = new VerifyCodeMailer(
                "", true, "", "", providerOf(sender), realI18n());

        assertThatCode(() -> mailer.sendVerifyCode(TO, CODE)).doesNotThrowAnyException();
        verify(sender, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    @DisplayName("SMTP 未配置且未开启降级：明确报错，不静默失败")
    void throwsWhenNoSmtpAndNoFallback() {
        JavaMailSender sender = mock(JavaMailSender.class);
        VerifyCodeMailer mailer = new VerifyCodeMailer(
                "", false, "", "", providerOf(sender), realI18n());

        assertThatThrownBy(() -> mailer.sendVerifyCode(TO, CODE))
                .isInstanceOf(BizException.class);
        verify(sender, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    @DisplayName("回归：host 为空串时即便 JavaMailSender bean 存在，也必须判定为未配置")
    void blankHostTreatedAsUnconfiguredEvenIfBeanExists() {
        JavaMailSender sender = mock(JavaMailSender.class);
        VerifyCodeMailer mailer = new VerifyCodeMailer(
                "", true, "   ", USER, providerOf(sender), realI18n());

        mailer.sendVerifyCode(TO, CODE);

        // 关键断言：不能因为 bean 存在就去真发信
        verify(sender, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    @DisplayName("host 为 null 时同样按未配置处理，不抛 NPE")
    void nullHostTreatedAsUnconfigured() {
        JavaMailSender sender = mock(JavaMailSender.class);
        VerifyCodeMailer mailer = new VerifyCodeMailer(
                null, true, null, null, providerOf(sender), realI18n());

        assertThatCode(() -> mailer.sendVerifyCode(TO, CODE)).doesNotThrowAnyException();
        verify(sender, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    @DisplayName("配置了 app.mail.from：发件人用它")
    void usesConfiguredFromAddress() {
        JavaMailSender sender = mock(JavaMailSender.class);
        VerifyCodeMailer mailer = new VerifyCodeMailer(
                "noreply@example.com", false, HOST, USER, providerOf(sender), realI18n());

        mailer.sendVerifyCode(TO, CODE);

        assertThat(captureSent(sender).getFrom()).isEqualTo("noreply@example.com");
    }

    @Test
    @DisplayName("回归：app.mail.from 留空时必须回退到 SMTP 账号，否则 QQ 邮箱报 501")
    void fallsBackToSmtpUsernameWhenFromBlank() {
        JavaMailSender sender = mock(JavaMailSender.class);
        VerifyCodeMailer mailer = new VerifyCodeMailer(
                "", false, HOST, USER, providerOf(sender), realI18n());

        mailer.sendVerifyCode(TO, CODE);

        assertThat(captureSent(sender).getFrom()).isEqualTo(USER);
    }

    @Test
    @DisplayName("from 与 username 均为空白（含空格）：回退判断不能让空白串蒙混过关")
    void whitespaceFromFallsBackToUsername() {
        JavaMailSender sender = mock(JavaMailSender.class);
        VerifyCodeMailer mailer = new VerifyCodeMailer(
                "   ", false, HOST, USER, providerOf(sender), realI18n());

        mailer.sendVerifyCode(TO, CODE);

        assertThat(captureSent(sender).getFrom()).isEqualTo(USER);
    }

    @Test
    @DisplayName("回归：SMTP 550 等投递异常不得把原始异常原文暴露给客户端")
    void sanitizesSmtpSendFailure() {
        LocaleContextHolder.set(Locale.US);
        JavaMailSender sender = mock(JavaMailSender.class);
        org.mockito.Mockito.doThrow(new MailSendException(
                "Failed messages: org.eclipse.angus.mail.smtp.SMTPSendFailedException: 550 "
                        + "The recipient may contain a non-existent account, please check the recipient address.\n"))
                .when(sender).send(any(SimpleMailMessage.class));
        VerifyCodeMailer mailer = new VerifyCodeMailer(
                "noreply@example.com", false, HOST, USER, providerOf(sender), realI18n());

        assertThatThrownBy(() -> mailer.sendVerifyCode(TO, CODE))
                .isInstanceOf(BizException.class)
                .hasMessageNotContaining("550")
                .hasMessageNotContaining("SMTPSendFailedException")
                .hasMessageNotContaining("recipient")
                .hasMessage("Unable to send verification email right now, please try again later");
    }

    @Test
    @DisplayName("英文环境下未配置 SMTP 时返回英文提示")
    void unconfiguredMessageUsesCurrentLocale() {
        LocaleContextHolder.set(Locale.US);
        VerifyCodeMailer mailer = new VerifyCodeMailer(
                "", false, "", "", providerOf(mock(JavaMailSender.class)), realI18n());

        assertThatThrownBy(() -> mailer.sendVerifyCode(TO, CODE))
                .isInstanceOf(BizException.class)
                .hasMessage("Email service is not configured, please try again later");
    }
}
