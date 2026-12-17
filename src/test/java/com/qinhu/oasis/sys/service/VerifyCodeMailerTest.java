package com.qinhu.oasis.sys.service;

import com.qinhu.oasis.common.exception.BizException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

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
 * <p>重点回归一个真实踩到的缺陷：引入 starter-mail 后，即使
 * {@code spring.mail.host} 是空串，自动配置仍会创建 {@link JavaMailSender} bean。
 * 若只判断 bean 是否存在，就会把"未配置 SMTP"误判为"已配置"，
 * 发信时抛 Authentication failed，本地开发完全走不通。</p>
 *
 * @author AiKiFan
 */
@DisplayName("VerifyCodeMailer 邮件发送与降级")
class VerifyCodeMailerTest {

    private static final String TO = "user@example.com";
    private static final String CODE = "123456";

    @SuppressWarnings("unchecked")
    private ObjectProvider<JavaMailSender> providerOf(JavaMailSender sender) {
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        return provider;
    }

    @Test
    @DisplayName("SMTP 已配置：真正调用发送")
    void sendsWhenSmtpConfigured() {
        JavaMailSender sender = mock(JavaMailSender.class);
        VerifyCodeMailer mailer = new VerifyCodeMailer(
                "noreply@example.com", false, "smtp.example.com", providerOf(sender));

        mailer.sendVerifyCode(TO, CODE);

        verify(sender).send(any(SimpleMailMessage.class));
    }

    @Test
    @DisplayName("SMTP 未配置但开启日志降级：不抛异常、不尝试发送")
    void logFallbackWhenNoSmtp() {
        JavaMailSender sender = mock(JavaMailSender.class);
        VerifyCodeMailer mailer = new VerifyCodeMailer(
                "", true, "", providerOf(sender));

        assertThatCode(() -> mailer.sendVerifyCode(TO, CODE)).doesNotThrowAnyException();
        verify(sender, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    @DisplayName("SMTP 未配置且未开启降级：明确报错，不静默失败")
    void throwsWhenNoSmtpAndNoFallback() {
        JavaMailSender sender = mock(JavaMailSender.class);
        VerifyCodeMailer mailer = new VerifyCodeMailer(
                "", false, "", providerOf(sender));

        assertThatThrownBy(() -> mailer.sendVerifyCode(TO, CODE))
                .isInstanceOf(BizException.class);
        verify(sender, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    @DisplayName("回归：host 为空串时即便 JavaMailSender bean 存在，也必须判定为未配置")
    void blankHostTreatedAsUnconfiguredEvenIfBeanExists() {
        JavaMailSender sender = mock(JavaMailSender.class);
        VerifyCodeMailer mailer = new VerifyCodeMailer(
                "", true, "   ", providerOf(sender));

        mailer.sendVerifyCode(TO, CODE);

        // 关键断言：不能因为 bean 存在就去真发信
        verify(sender, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    @DisplayName("host 为 null 时同样按未配置处理，不抛 NPE")
    void nullHostTreatedAsUnconfigured() {
        JavaMailSender sender = mock(JavaMailSender.class);
        VerifyCodeMailer mailer = new VerifyCodeMailer(
                null, true, null, providerOf(sender));

        assertThatCode(() -> mailer.sendVerifyCode(TO, CODE)).doesNotThrowAnyException();
        verify(sender, never()).send(any(SimpleMailMessage.class));
    }
}