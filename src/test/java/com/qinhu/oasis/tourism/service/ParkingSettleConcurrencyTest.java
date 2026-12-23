package com.qinhu.oasis.tourism.service;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.tourism.dto.ParkingSpotVO;
import com.qinhu.oasis.tourism.entity.BizOrder;
import com.qinhu.oasis.tourism.entity.ParkingSpace;
import com.qinhu.oasis.tourism.entity.ParkingSpot;
import com.qinhu.oasis.tourism.mapper.BizOrderMapper;
import com.qinhu.oasis.tourism.mapper.ParkingSpaceMapper;
import com.qinhu.oasis.tourism.mapper.ParkingSpotMapper;
import com.qinhu.oasis.tourism.service.impl.ParkingServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 停车结算并发防护测试
 * <p>回归防护：{@code settleSpot} 与 {@code bookSpot} 属同一类"先查后改"竞态，
 * 双击或并发结算会导致同一车位被重复结算、订单被重复置为已完成并重复计费。
 * 修复方式与预约一致——用条件更新 {@code WHERE status <> 0} 做数据库层兜底。</p>
 *
 * @author AiKiFan
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ParkingService 结算并发防护")
class ParkingSettleConcurrencyTest {

    private static final Long USER_ID = 100L;
    private static final Long SPOT_ID = 5L;
    private static final Long ZONE_ID = 1L;
    private static final Long ORDER_ID = 777L;

    @Mock
    private ParkingSpaceMapper parkingSpaceMapper;
    @Mock
    private BizOrderMapper bizOrderMapper;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private I18nUtil i18nUtil;
    @Mock
    private ParkingSpotMapper parkingSpotMapper;

    @InjectMocks
    private ParkingServiceImpl parkingService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(parkingService, "parkingSpotMapper", parkingSpotMapper);
        when(i18nUtil.msg(any(ResultCode.class))).thenReturn("error");
        when(bizOrderMapper.settleParkingOrder(anyLong(), any(LocalDateTime.class),
                any(BigDecimal.class), any(BigDecimal.class))).thenReturn(1);
    }

    private ParkingSpot occupiedSpot() {
        ParkingSpot s = new ParkingSpot();
        s.setId(SPOT_ID);
        s.setZoneId(ZONE_ID);
        s.setSpotCode("A-01");
        s.setStatus(1);
        s.setUserId(USER_ID);
        s.setVehicleNo("鄂A12345");
        s.setOrderId(ORDER_ID);
        s.setStartTime(LocalDateTime.now().minusHours(1));
        return s;
    }

    private ParkingSpot freedSpot() {
        ParkingSpot s = new ParkingSpot();
        s.setId(SPOT_ID);
        s.setZoneId(ZONE_ID);
        s.setSpotCode("A-01");
        s.setStatus(0);
        return s;
    }

    private ParkingSpace zone() {
        ParkingSpace space = new ParkingSpace();
        space.setId(ZONE_ID);
        space.setHourlyRate(new BigDecimal("5.00"));
        return space;
    }

    @Test
    @DisplayName("并发结算兜底：条件重置影响行数为 0 时拒绝结算（防重复计费）")
    void shouldRejectWhenConditionalResetAffectsNoRow() {
        when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(occupiedSpot());
        when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(zone());
        BizOrder order = new BizOrder();
        order.setId(ORDER_ID);
        when(bizOrderMapper.selectById(ORDER_ID)).thenReturn(order);
        // 模拟：读到时是已占用，但执行重置时已被另一个并发请求抢先结算 → 影响行数 0
        when(parkingSpotMapper.resetSpotConditionally(anyLong())).thenReturn(0);

        assertThatThrownBy(() -> parkingService.settleSpot(SPOT_ID, USER_ID))
                .isInstanceOf(BizException.class);

        // 重复结算不能再次修改订单金额/状态
        verify(bizOrderMapper, never()).updatePaidAmount(anyLong(), any(BigDecimal.class));
        verify(bizOrderMapper, never()).updateStatus(anyLong(), anyInt());
        verify(bizOrderMapper, never()).settleParkingOrder(anyLong(), any(LocalDateTime.class),
                any(BigDecimal.class), any(BigDecimal.class));
    }

    @Test
    @DisplayName("正常结算：条件重置影响行数为 1 时完成订单并返回费用")
    void shouldSettleWhenConditionalResetSucceeds() {
        when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(occupiedSpot(), freedSpot());
        when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(zone());
        BizOrder order = new BizOrder();
        order.setId(ORDER_ID);
        when(bizOrderMapper.selectById(ORDER_ID)).thenReturn(order);
        when(parkingSpotMapper.resetSpotConditionally(anyLong())).thenReturn(1);

        ParkingSpotVO vo = parkingService.settleSpot(SPOT_ID, USER_ID);

        assertThat(vo.getTotalAmount()).isEqualByComparingTo(new BigDecimal("5.00"));
        verify(parkingSpotMapper).resetSpotConditionally(SPOT_ID);
        verify(bizOrderMapper).settleParkingOrder(eq(ORDER_ID), any(LocalDateTime.class),
                eq(new BigDecimal("5.00")), eq(new BigDecimal("5.00")));
        verify(bizOrderMapper, never()).updatePaidAmount(anyLong(), any(BigDecimal.class));
    }
}
