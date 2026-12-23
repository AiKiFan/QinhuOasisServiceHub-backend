package com.qinhu.oasis.tourism.service;

import com.qinhu.oasis.tourism.dto.BookSpotReq;
import com.qinhu.oasis.tourism.dto.ParkingSpotVO;
import com.qinhu.oasis.tourism.entity.BizOrder;
import com.qinhu.oasis.tourism.entity.ParkingSpace;
import com.qinhu.oasis.tourism.entity.ParkingSpot;
import com.qinhu.oasis.tourism.mapper.BizOrderMapper;
import com.qinhu.oasis.tourism.mapper.ParkingSpaceMapper;
import com.qinhu.oasis.tourism.mapper.ParkingSpotMapper;
import com.qinhu.oasis.tourism.service.impl.ParkingServiceImpl;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ParkingServiceImpl} 单元测试
 * <p>覆盖车位预约的并发防护、条件更新兜底与离场结算计费逻辑</p>
 *
 * @author AiKiFan
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ParkingService 车位预约与结算")
class ParkingServiceImplTest {

    private static final Long USER_ID = 100L;
    private static final Long SPOT_ID = 5L;
    private static final Long ZONE_ID = 1L;
    private static final String VEHICLE_NO = "鄂A12345";
    private static final Long ORDER_ID = 777L;

    @Mock
    private ParkingSpaceMapper parkingSpaceMapper;
    @Mock
    private BizOrderMapper bizOrderMapper;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private I18nUtil i18nUtil;
    @Mock
    private ParkingSpotMapper parkingSpotMapper;

    @InjectMocks
    private ParkingServiceImpl parkingService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(parkingService, "parkingSpotMapper", parkingSpotMapper);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(i18nUtil.msg(any(ResultCode.class))).thenReturn("error");
        // 真实 Mapper 配置了 useGeneratedKeys=true 会回填主键，Mock 需模拟该行为，
        // 否则 order.getId() 为 null，后续条件更新无法匹配到对应桩。
        doAnswer(inv -> {
            BizOrder o = inv.getArgument(0);
            if (o.getId() == null) {
                o.setId(ORDER_ID);
            }
            return 1;
        }).when(bizOrderMapper).insert(any(BizOrder.class));
        when(bizOrderMapper.settleParkingOrder(anyLong(), any(LocalDateTime.class),
                any(BigDecimal.class), any(BigDecimal.class))).thenReturn(1);
    }

    private ParkingSpot spot(int status) {
        ParkingSpot s = new ParkingSpot();
        s.setId(SPOT_ID);
        s.setZoneId(ZONE_ID);
        s.setSpotCode("A-01");
        s.setStatus(status);
        s.setChargerType(0);
        return s;
    }

    private BookSpotReq bookReq() {
        BookSpotReq req = new BookSpotReq();
        req.setSpotId(SPOT_ID);
        req.setVehicleNo(VEHICLE_NO);
        return req;
    }

    @Nested
    @DisplayName("预约车位")
    class BookSpot {

        @Test
        @DisplayName("空闲车位预约成功：插入订单、占用车位、返回占用状态")
        void shouldBookFreeSpot() {
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(spot(0), spot(1));
            when(parkingSpotMapper.selectOccupiedByVehicleNo(VEHICLE_NO)).thenReturn(null);
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(true);
            when(parkingSpotMapper.updateSpotConditionally(anyLong(), anyInt(), anyInt(), anyString(),
                    anyLong(), anyLong(), any(LocalDateTime.class))).thenReturn(1);

            ParkingSpotVO vo = parkingService.bookSpot(bookReq(), USER_ID);

            assertThat(vo).isNotNull();
            assertThat(vo.getId()).isEqualTo(SPOT_ID);
            verify(bizOrderMapper).insert(any(BizOrder.class));
        }

        @Test
        @DisplayName("车位已被占用时预约失败并抛出业务异常")
        void shouldRejectOccupiedSpot() {
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(spot(1));

            assertThatThrownBy(() -> parkingService.bookSpot(bookReq(), USER_ID))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.PARKING_STOCK_EMPTY);

            verify(bizOrderMapper, never()).insert(any(BizOrder.class));
        }

        @Test
        @DisplayName("同一车牌已占用其他车位时拒绝预约")
        void shouldRejectDuplicateVehicle() {
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(spot(0));
            ParkingSpot occupied = spot(1);
            occupied.setVehicleNo(VEHICLE_NO);
            when(parkingSpotMapper.selectOccupiedByVehicleNo(VEHICLE_NO)).thenReturn(occupied);

            assertThatThrownBy(() -> parkingService.bookSpot(bookReq(), USER_ID))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.PARKING_VEHICLE_DUPLICATE);

            verify(bizOrderMapper, never()).insert(any(BizOrder.class));
        }

        @Test
        @DisplayName("并发争抢同一车位：未取得分布式锁时抛出业务异常且不落库")
        void shouldRejectWhenLockNotAcquired() {
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(spot(0));
            when(parkingSpotMapper.selectOccupiedByVehicleNo(VEHICLE_NO)).thenReturn(null);
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(false);

            assertThatThrownBy(() -> parkingService.bookSpot(bookReq(), USER_ID))
                    .isInstanceOf(BizException.class);

            verify(bizOrderMapper, never()).insert(any(BizOrder.class));
            verify(parkingSpotMapper, never()).updateSpotConditionally(anyLong(), anyInt(), anyInt(), anyString(),
                    anyLong(), anyLong(), any(LocalDateTime.class));
        }

        @Test
        @DisplayName("并发窗口兜底：条件更新影响行数为 0 时预约失败（防超卖）")
        void shouldFailWhenConditionalUpdateAffectsNoRow() {
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(spot(0));
            when(parkingSpotMapper.selectOccupiedByVehicleNo(VEHICLE_NO)).thenReturn(null);
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(true);
            // 模拟：读到的状态是空闲，但执行更新时车位已被他人抢占 → 影响行数 0
            when(parkingSpotMapper.updateSpotConditionally(anyLong(), anyInt(), anyInt(), anyString(),
                    anyLong(), anyLong(), any(LocalDateTime.class))).thenReturn(0);

            assertThatThrownBy(() -> parkingService.bookSpot(bookReq(), USER_ID))
                    .isInstanceOf(BizException.class);
        }

        @Test
        @DisplayName("预约成功后释放分布式锁")
        void shouldReleaseLockAfterBooking() {
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(spot(0), spot(1));
            when(parkingSpotMapper.selectOccupiedByVehicleNo(VEHICLE_NO)).thenReturn(null);
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(true);
            when(parkingSpotMapper.updateSpotConditionally(anyLong(), anyInt(), anyInt(), anyString(),
                    anyLong(), anyLong(), any(LocalDateTime.class))).thenReturn(1);

            parkingService.bookSpot(bookReq(), USER_ID);

            verify(stringRedisTemplate, times(1)).delete(anyString());
        }

        @Test
        @DisplayName("未取得锁时不应释放他人的锁")
        void shouldNotReleaseLockWhenNotAcquired() {
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(spot(0));
            when(parkingSpotMapper.selectOccupiedByVehicleNo(VEHICLE_NO)).thenReturn(null);
            when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                    .thenReturn(false);

            assertThatThrownBy(() -> parkingService.bookSpot(bookReq(), USER_ID))
                    .isInstanceOf(BizException.class);

            verify(stringRedisTemplate, never()).delete(anyString());
        }

        @Test
        @DisplayName("车位不存在时抛出 404 业务异常")
        void shouldRejectMissingSpot() {
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(null);

            assertThatThrownBy(() -> parkingService.bookSpot(bookReq(), USER_ID))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.NOT_FOUND);
        }
    }

    @Nested
    @DisplayName("离场结算")
    class SettleSpot {

        private ParkingSpot occupiedSpot(LocalDateTime start, Long ownerId) {
            ParkingSpot s = spot(1);
            s.setUserId(ownerId);
            s.setVehicleNo(VEHICLE_NO);
            s.setStartTime(start);
            s.setOrderId(777L);
            return s;
        }

        private ParkingSpace zone(String rate) {
            ParkingSpace space = new ParkingSpace();
            space.setId(ZONE_ID);
            space.setHourlyRate(new BigDecimal(rate));
            return space;
        }

        @Test
        @DisplayName("不足 1 小时按 1 小时计费")
        void shouldChargeMinimumOneHour() {
            LocalDateTime start = LocalDateTime.now().minusMinutes(10);
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(occupiedSpot(start, USER_ID));
            when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(zone("5.00"));
            ParkingSpot freed = spot(0);
            freed.setId(SPOT_ID);
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(occupiedSpot(start, USER_ID), freed);
            BizOrder order = new BizOrder();
            order.setId(777L);
            when(bizOrderMapper.selectById(777L)).thenReturn(order);
            when(parkingSpotMapper.resetSpotConditionally(anyLong())).thenReturn(1);

            ParkingSpotVO vo = parkingService.settleSpot(SPOT_ID, USER_ID);

            assertThat(vo.getTotalAmount()).isEqualByComparingTo(new BigDecimal("5.00"));
            assertThat(vo.getNormalHours()).isEqualTo(1.0);
        }

        @Test
        @DisplayName("2 小时 30 分钟向上取整为 3 小时计费")
        void shouldRoundUpToNextHour() {
            LocalDateTime start = LocalDateTime.now().minusMinutes(150);
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(occupiedSpot(start, USER_ID));
            when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(zone("5.00"));
            ParkingSpot freed = spot(0);
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(occupiedSpot(start, USER_ID), freed);
            BizOrder order = new BizOrder();
            order.setId(777L);
            when(bizOrderMapper.selectById(777L)).thenReturn(order);
            when(parkingSpotMapper.resetSpotConditionally(anyLong())).thenReturn(1);

            ParkingSpotVO vo = parkingService.settleSpot(SPOT_ID, USER_ID);

            assertThat(vo.getTotalAmount()).isEqualByComparingTo(new BigDecimal("15.00"));
            assertThat(vo.getNormalHours()).isEqualTo(3.0);
        }

        @Test
        @DisplayName("非本人预约的车位拒绝结算")
        void shouldRejectSettlingOthersSpot() {
            when(parkingSpotMapper.selectById(SPOT_ID))
                    .thenReturn(occupiedSpot(LocalDateTime.now().minusHours(1), 999L));

            assertThatThrownBy(() -> parkingService.settleSpot(SPOT_ID, USER_ID))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.FORBIDDEN);

            verify(parkingSpotMapper, never()).resetSpotConditionally(anyLong());
        }

        @Test
        @DisplayName("超时车位(status=2)仍可正常结算：不能因并发防护而锁死超时车位")
        void shouldSettleOvertimeSpot() {
            ParkingSpot overtime = occupiedSpot(LocalDateTime.now().minusHours(3), USER_ID);
            overtime.setStatus(2);
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(overtime);
            when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(zone("5.00"));
            ParkingSpot freed = spot(0);
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(overtime, freed);
            BizOrder order = new BizOrder();
            order.setId(777L);
            when(bizOrderMapper.selectById(777L)).thenReturn(order);
            when(parkingSpotMapper.resetSpotConditionally(anyLong())).thenReturn(1);

            ParkingSpotVO vo = parkingService.settleSpot(SPOT_ID, USER_ID);

            assertThat(vo.getTotalAmount()).isEqualByComparingTo(new BigDecimal("15.00"));
            verify(parkingSpotMapper).resetSpotConditionally(SPOT_ID);
            verify(bizOrderMapper).settleParkingOrder(eq(777L), any(LocalDateTime.class),
                    eq(new BigDecimal("15.00")), eq(new BigDecimal("15.00")));
        }

        @Test
        @DisplayName("空闲车位无需结算")
        void shouldRejectSettlingFreeSpot() {
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(spot(0));

            assertThatThrownBy(() -> parkingService.settleSpot(SPOT_ID, USER_ID))
                    .isInstanceOf(BizException.class);

            verify(parkingSpotMapper, never()).resetSpotConditionally(anyLong());
        }

        @Test
        @DisplayName("结算成功后重置车位并完成订单")
        void shouldResetSpotAndCompleteOrder() {
            LocalDateTime start = LocalDateTime.now().minusHours(1);
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(occupiedSpot(start, USER_ID));
            when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(zone("5.00"));
            ParkingSpot freed = spot(0);
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(occupiedSpot(start, USER_ID), freed);
            BizOrder order = new BizOrder();
            order.setId(777L);
            when(bizOrderMapper.selectById(777L)).thenReturn(order);
            when(parkingSpotMapper.resetSpotConditionally(anyLong())).thenReturn(1);

            parkingService.settleSpot(SPOT_ID, USER_ID);

            verify(parkingSpotMapper).resetSpotConditionally(SPOT_ID);
            verify(bizOrderMapper).settleParkingOrder(eq(777L), any(LocalDateTime.class),
                    eq(new BigDecimal("5.00")), eq(new BigDecimal("5.00")));
            verify(bizOrderMapper, never()).updateStatus(anyLong(), anyInt());
            verify(bizOrderMapper, never()).updatePaidAmount(anyLong(), any(BigDecimal.class));
        }

        @Test
        @DisplayName("区域费率缺失时拒绝结算，不释放车位也不写订单")
        void shouldRejectWhenRateMissing() {
            when(parkingSpotMapper.selectById(SPOT_ID))
                    .thenReturn(occupiedSpot(LocalDateTime.now().minusHours(1), USER_ID));
            when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(null);

            assertThatThrownBy(() -> parkingService.settleSpot(SPOT_ID, USER_ID))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.PARKING_RATE_NOT_CONFIGURED);

            verify(parkingSpotMapper, never()).resetSpotConditionally(anyLong());
            verify(bizOrderMapper, never()).settleParkingOrder(anyLong(), any(LocalDateTime.class),
                    any(BigDecimal.class), any(BigDecimal.class));
        }

        @Test
        @DisplayName("订单条件结算影响行数为 0 时抛业务异常")
        void shouldThrowWhenOrderConditionalUpdateAffectsNoRow() {
            when(parkingSpotMapper.selectById(SPOT_ID))
                    .thenReturn(occupiedSpot(LocalDateTime.now().minusHours(1), USER_ID));
            when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(zone("5.00"));
            when(parkingSpotMapper.resetSpotConditionally(SPOT_ID)).thenReturn(1);
            when(bizOrderMapper.settleParkingOrder(anyLong(), any(LocalDateTime.class),
                    any(BigDecimal.class), any(BigDecimal.class))).thenReturn(0);

            assertThatThrownBy(() -> parkingService.settleSpot(SPOT_ID, USER_ID))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.ORDER_STATUS_INVALID);

            verify(parkingSpotMapper).resetSpotConditionally(SPOT_ID);
        }

        @Test
        @DisplayName("结算后返回的 VO 金额字段一致")
        void shouldReturnConsistentFeeFields() {
            LocalDateTime start = LocalDateTime.now().minusHours(2);
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(occupiedSpot(start, USER_ID));
            when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(zone("6.00"));
            ParkingSpot freed = spot(0);
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(occupiedSpot(start, USER_ID), freed);
            BizOrder order = new BizOrder();
            order.setId(777L);
            when(bizOrderMapper.selectById(777L)).thenReturn(order);
            when(parkingSpotMapper.resetSpotConditionally(anyLong())).thenReturn(1);

            ParkingSpotVO vo = parkingService.settleSpot(SPOT_ID, USER_ID);

            assertThat(vo.getTotalAmount()).isEqualByComparingTo(new BigDecimal("12.00"));
            assertThat(vo.getNormalFee()).isEqualByComparingTo(vo.getTotalAmount());
            assertThat(vo.getOvertimeFee()).isEqualByComparingTo(BigDecimal.ZERO);
        }
    }

    @Nested
    @DisplayName("查询车位")
    class QuerySpots {

        @Test
        @DisplayName("查询区域车位时按实体字段转换为 VO")
        void shouldMapSpotsToVo() {
            when(parkingSpotMapper.selectByZoneId(ZONE_ID)).thenReturn(List.of(spot(0)));

            List<ParkingSpotVO> result = parkingService.getZoneSpots(ZONE_ID, USER_ID);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getSpotCode()).isEqualTo("A-01");
            assertThat(result.get(0).getZoneId()).isEqualTo(ZONE_ID);
        }

        @Test
        @DisplayName("车位 Mapper 未注入时返回空列表而不抛异常")
        void shouldReturnEmptyWhenMapperMissing() {
            ReflectionTestUtils.setField(parkingService, "parkingSpotMapper", null);

            assertThat(parkingService.getZoneSpots(ZONE_ID, USER_ID)).isEmpty();
        }
    }
}
