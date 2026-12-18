package com.qinhu.oasis.common.exception;

import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.Result;
import com.qinhu.oasis.common.result.ResultCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 全局异常处理器安全与国际化回归测试
 */
@DisplayName("GlobalExceptionHandler 异常脱敏与国际化")
class GlobalExceptionHandlerTest {

    private I18nUtil realI18n() {
        ResourceBundleMessageSource messageSource = new ResourceBundleMessageSource();
        messageSource.setBasename("i18n/messages");
        messageSource.setDefaultEncoding("UTF-8");
        return new I18nUtil(messageSource);
    }

    @Test
    @DisplayName("未捕获异常不向前端返回原始内部异常信息")
    void unexpectedExceptionDoesNotLeakInternalMessage() {
        com.qinhu.oasis.common.i18n.LocaleContextHolder.set(Locale.US);
        try {
            GlobalExceptionHandler handler = new GlobalExceptionHandler(realI18n());
            String internal = "Failed messages: org.eclipse.angus.mail.smtp.SMTPSendFailedException: 550 recipient rejected";

            Result<Void> result = handler.handleException(new RuntimeException(internal));

            assertThat(result.getCode()).isEqualTo(ResultCode.SERVER_ERROR.getCode());
            assertThat(result.getMessage())
                    .isEqualTo("Internal server error")
                    .doesNotContain("550")
                    .doesNotContain("SMTP");
        } finally {
            com.qinhu.oasis.common.i18n.LocaleContextHolder.clear();
        }
    }
}
