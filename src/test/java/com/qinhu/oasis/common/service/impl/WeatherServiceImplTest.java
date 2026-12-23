package com.qinhu.oasis.common.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.qinhu.oasis.common.dto.WeatherVO;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("WeatherServiceImpl 坐标规范化、缓存降级与元信息")
class WeatherServiceImplTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private ObjectMapper objectMapper;
    private WeatherServiceImpl service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        objectMapper = new ObjectMapper();

        ResourceBundleMessageSource messageSource = new ResourceBundleMessageSource();
        messageSource.setBasename("i18n/messages");
        messageSource.setDefaultEncoding("UTF-8");

        service = new WeatherServiceImpl(redisTemplate, objectMapper, new I18nUtil(messageSource));
        ReflectionTestUtils.setField(service, "baseUrl", "https://example.invalid");
    }

    @Test
    @DisplayName("不同精度坐标量化为相同缓存 key")
    void quantizesDifferentPrecisionToSameKey() {
        assertThat(WeatherServiceImpl.formatLocation(114.3700001, 27.6200001))
                .isEqualTo("114.37,27.62")
                .isEqualTo(WeatherServiceImpl.formatLocation(114.37, 27.62));
    }

    @Test
    @DisplayName("量化逻辑正确处理负数与 -0.0")
    void normalizesNegativeAndNegativeZero() {
        assertThat(WeatherServiceImpl.normalizeCoordinate(-1.235)).isEqualTo(-1.24);
        assertThat(WeatherServiceImpl.normalizeCoordinate(-0.001)).isEqualTo(0.0);
        assertThat(Double.doubleToRawLongBits(WeatherServiceImpl.normalizeCoordinate(-0.001)))
                .isEqualTo(Double.doubleToRawLongBits(0.0));
        assertThat(WeatherServiceImpl.formatLocation(-0.0, -0.0)).isEqualTo("0.00,0.00");
    }

    @Test
    @DisplayName("非法坐标在服务层直接返回参数错误")
    void rejectsInvalidCoordinates() {
        assertThatThrownBy(() -> service.getWeather(200, 27.62))
                .isInstanceOf(BizException.class)
                .extracting("resultCode")
                .isEqualTo(ResultCode.PARAM_ERROR);
        assertThatThrownBy(() -> service.getWeather(114.37, -100))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.getWeather(Double.NaN, 27.62))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.getWeather(114.37, Double.POSITIVE_INFINITY))
                .isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("实时缓存命中返回 live 元信息并读取量化后的 key")
    void returnsLiveMetadataFromRealtimeCache() throws Exception {
        WeatherVO cached = WeatherVO.builder()
                .temp("21").obsTime("2026-12-23T10:00:00+08:00")
                .forecast(List.of()).stale(false).source("live")
                .fetchedAt("2026-12-23T10:00:01+08:00")
                .build();
        String key = "weather:now:114.37,27.62";
        when(valueOps.get(key)).thenReturn(objectMapper.writeValueAsString(cached));

        WeatherVO result = service.getWeather(114.3700001, 27.6200001);

        assertThat(result.getStale()).isFalse();
        assertThat(result.getSource()).isEqualTo("live");
        assertThat(result.getFetchedAt()).isEqualTo("2026-12-23T10:00:01+08:00");
        verify(valueOps).get("weather:now:114.37,27.62");
        verify(valueOps, never()).set(anyString(), anyString(), anyLong(), any(TimeUnit.class));
    }

    @Test
    @DisplayName("外部接口失败时降级为 24 小时快照并标记 stale/cache24h，不写回缓存")
    void fallsBackTo24HourCacheWithoutPollutingRedis() throws Exception {
        WeatherVO lastCached = WeatherVO.builder()
                .temp("18").obsTime("2026-12-22T20:00:00+08:00")
                .forecast(List.of()).stale(false).source("live")
                .fetchedAt("2026-12-22T20:00:01+08:00")
                .build();
        when(valueOps.get("weather:now:114.37,27.62")).thenReturn(null);
        when(valueOps.get("weather:last:114.37,27.62"))
                .thenReturn(objectMapper.writeValueAsString(lastCached));

        WeatherVO result = service.getWeather(114.3700001, 27.6200001);

        assertThat(result.getStale()).isTrue();
        assertThat(result.getSource()).isEqualTo("cache24h");
        assertThat(result.getFetchedAt()).isEqualTo("2026-12-22T20:00:01+08:00");
        verify(valueOps, never()).set(anyString(), anyString(), anyLong(), any(TimeUnit.class));
    }

    @Test
    @DisplayName("无实时缓存且无 24 小时快照时返回 mock 并标记 stale/mock")
    void fallsBackToMockWithoutPollutingRedis() {
        when(valueOps.get(anyString())).thenReturn(null);

        WeatherVO result = service.getWeather(114.37, 27.62);

        assertThat(result.getStale()).isTrue();
        assertThat(result.getSource()).isEqualTo("mock");
        assertThat(result.getFetchedAt()).isNotBlank();
        assertThat(result.getForecast()).hasSize(3);
        verify(valueOps, never()).set(anyString(), anyString(), anyLong(), any(TimeUnit.class));
    }

    @Test
    @DisplayName("外部接口解析成功时实时数据标记 stale=false/source=live")
    void marksLiveResponseFromExternalApi() {
        String nowBody = "{\"code\":\"200\",\"now\":{\"temp\":\"25\",\"feelsLike\":\"24\",\"icon\":\"100\","
                + "\"text\":\"晴\",\"windDir\":\"南风\",\"windScale\":\"2\",\"humidity\":\"60\","
                + "\"obsTime\":\"2026-12-23T10:00:00+08:00\"}}";
        String forecastBody = "{\"code\":\"200\",\"daily\":[{\"fxDate\":\"2026-12-24\","
                + "\"tempMax\":\"28\",\"tempMin\":\"18\",\"iconDay\":\"100\",\"textDay\":\"晴\"}]}";

        WeatherVO result = ReflectionTestUtils.invokeMethod(service, "parseResponse", nowBody, forecastBody);

        assertThat(result).isNotNull();
        assertThat(result.getStale()).isFalse();
        assertThat(result.getSource()).isEqualTo("live");
        assertThat(result.getFetchedAt()).isNotBlank();
        assertThat(result.getForecast()).hasSize(1);
    }
}