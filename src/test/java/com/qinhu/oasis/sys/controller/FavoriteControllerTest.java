package com.qinhu.oasis.sys.controller;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.i18n.LocaleContextHolder;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.sys.service.FavoriteService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@DisplayName("FavoriteController 未登录返回统一 401 业务异常")
class FavoriteControllerTest {

    private FavoriteService favoriteService;
    private FavoriteController controller;

    @BeforeEach
    void setUp() {
        favoriteService = mock(FavoriteService.class);
        ResourceBundleMessageSource messageSource = new ResourceBundleMessageSource();
        messageSource.setBasename("i18n/messages");
        messageSource.setDefaultEncoding("UTF-8");
        controller = new FavoriteController(favoriteService, new I18nUtil(messageSource));
    }

    @AfterEach
    void tearDown() {
        LocaleContextHolder.clear();
    }

    @Test
    @DisplayName("匿名获取收藏列表返回 401 业务异常，文案随语言变化")
    void anonymousRequestThrowsLocalizedUnauthorized() {
        LocaleContextHolder.set(Locale.SIMPLIFIED_CHINESE);
        assertThatThrownBy(() -> controller.getFavoritesByType("scenic", 1, 10))
                .isInstanceOf(BizException.class)
                .hasMessage("未登录或登录已过期")
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.UNAUTHORIZED);

        LocaleContextHolder.set(Locale.US);
        assertThatThrownBy(() -> controller.getAllFavorites())
                .isInstanceOf(BizException.class)
                .hasMessage("Not authenticated or session expired");
    }

    @Test
    @DisplayName("匿名添加和取消收藏均返回 401，且不调用业务服务")
    void anonymousWriteThrowsUnauthorized() {
        assertThatThrownBy(() -> controller.addFavorite(new com.qinhu.oasis.sys.dto.FavoriteReq()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.UNAUTHORIZED);
        assertThatThrownBy(() -> controller.removeFavorite("scenic", 1L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.UNAUTHORIZED);
        verify(favoriteService, never()).addFavorite(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.any());
        verify(favoriteService, never()).removeFavorite(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    @DisplayName("匿名查询收藏状态仍返回 false")
    void anonymousCheckReturnsFalse() {
        assertThat(controller.checkFavorite("scenic", 1L).getData()).isFalse();
    }
}