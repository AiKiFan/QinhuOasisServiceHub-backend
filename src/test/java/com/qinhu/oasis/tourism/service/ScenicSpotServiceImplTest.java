package com.qinhu.oasis.tourism.service;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.tourism.mapper.ScenicSpotMapper;
import com.qinhu.oasis.tourism.service.impl.ScenicSpotServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ScenicSpotService 景点详情")
class ScenicSpotServiceImplTest {

    @Mock
    private ScenicSpotMapper scenicSpotMapper;
    @Mock
    private I18nUtil i18nUtil;

    @Test
    @DisplayName("景点不存在时抛 BizException(NOT_FOUND) 并走国际化文案")
    void shouldThrowBizExceptionWhenSpotMissing() {
        when(scenicSpotMapper.selectById(999L)).thenReturn(null);
        when(i18nUtil.msg(ResultCode.NOT_FOUND)).thenReturn("资源不存在");
        ScenicSpotServiceImpl service = new ScenicSpotServiceImpl(scenicSpotMapper, i18nUtil);

        assertThatThrownBy(() -> service.getScenicSpotDetail(999L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.NOT_FOUND);

        verify(i18nUtil).msg(ResultCode.NOT_FOUND);
    }
}