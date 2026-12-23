package com.qinhu.oasis.common.controller;

import com.qinhu.oasis.common.dto.WeatherVO;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.Result;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.service.WeatherService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("WeatherController 经纬度参数校验")
class WeatherControllerTest {

    private WeatherService weatherService;
    private WeatherController controller;

    @BeforeEach
    void setUp() {
        weatherService = mock(WeatherService.class);
        ResourceBundleMessageSource messageSource = new ResourceBundleMessageSource();
        messageSource.setBasename("i18n/messages");
        messageSource.setDefaultEncoding("UTF-8");
        controller = new WeatherController(weatherService, new I18nUtil(messageSource));
    }

    @Test
    @DisplayName("经度越界返回参数错误")
    void rejectsLonOutOfRange() {
        assertThatThrownBy(() -> controller.getWeather(200, 27.62))
                .isInstanceOf(BizException.class)
                .extracting("resultCode")
                .isEqualTo(ResultCode.PARAM_ERROR);
        verify(weatherService, never()).getWeather(200, 27.62);
    }

    @Test
    @DisplayName("纬度越界返回参数错误")
    void rejectsLatOutOfRange() {
        assertThatThrownBy(() -> controller.getWeather(114.37, -100))
                .isInstanceOf(BizException.class)
                .extracting("resultCode")
                .isEqualTo(ResultCode.PARAM_ERROR);
    }

    @Test
    @DisplayName("NaN 与 Infinity 均返回参数错误")
    void rejectsNonFiniteCoordinates() {
        assertThatThrownBy(() -> controller.getWeather(Double.NaN, 27.62))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> controller.getWeather(114.37, Double.POSITIVE_INFINITY))
                .isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("合法坐标正常委托给天气服务")
    void delegatesValidCoordinates() {
        WeatherVO expected = WeatherVO.builder().temp("20").build();
        when(weatherService.getWeather(114.37, 27.62)).thenReturn(expected);

        Result<WeatherVO> result = controller.getWeather(114.37, 27.62);

        assertThat(result.getCode()).isEqualTo(ResultCode.SUCCESS.getCode());
        assertThat(result.getData()).isSameAs(expected);
    }
}