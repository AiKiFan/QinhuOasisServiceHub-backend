package com.qinhu.oasis.tourism.service;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.sys.entity.SysUser;
import com.qinhu.oasis.sys.mapper.SysUserMapper;
import com.qinhu.oasis.tourism.dto.ParkingOccupantVO;
import com.qinhu.oasis.tourism.entity.BizOrder;
import com.qinhu.oasis.tourism.entity.ParkingSpace;
import com.qinhu.oasis.tourism.entity.ParkingSpot;
import com.qinhu.oasis.tourism.mapper.BizOrderMapper;
import com.qinhu.oasis.tourism.mapper.ParkingSpaceMapper;
import com.qinhu.oasis.tourism.mapper.ParkingSpotMapper;
import com.qinhu.oasis.tourism.service.impl.ParkingServiceImpl;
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
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

/**
 * 管理员查看车位占用者详情 — 单元测试
 * <p>该接口只向管理员暴露占用者 PII（昵称/用户名/手机号/邮箱），
 * 因此权限与边界校验必须严格。</p>
 *
 * @author AiKiFan
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ParkingService 管理员查看占用者详情")
class ParkingOccupantTest {

    private static final Long SPOT_ID = 5L;
    private static final Long ZONE_ID = 1L;
    private static final Long OCCUPANT_USER_ID = 33L;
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
    @Mock
    private SysUserMapper sysUserMapper;

    @InjectMocks
    private ParkingServiceImpl parkingService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(parkingService, "parkingSpotMapper", parkingSpotMapper);
        when(i18nUtil.msg(any(ResultCode.class))).thenReturn("error");
    }

    private ParkingSpot occupiedSpot() {
        ParkingSpot s = new ParkingSpot();
        s.setId(SPOT_ID);
        s.setZoneId(ZONE_ID);
        s.setSpotCode("A-01");
        s.setStatus(1);
        s.setVehicleNo("鄂A12345");
        s.setUserId(OCCUPANT_USER_ID);
        s.setOrderId(ORDER_ID);
        s.setStartTime(LocalDateTime.now().minusHours(2));
        return s;
    }

    private SysUser occupant() {
        SysUser u = new SysUser();
        u.setId(OCCUPANT_USER_ID);
        u.setNickname("张三");
        u.setUsername("zhangsan");
        u.setPhone("13800138000");
        u.setEmail("zhangsan@example.com");
        return u;
    }

    private ParkingSpace zone(String rate) {
        ParkingSpace space = new ParkingSpace();
        space.setId(ZONE_ID);
        space.setHourlyRate(new BigDecimal(rate));
        return space;
    }

    private BizOrder order() {
        BizOrder o = new BizOrder();
        o.setId(ORDER_ID);
        o.setOrderNo("P20261216001");
        o.setStatus(0);
        return o;
    }

    @Nested
    @DisplayName("正常查询")
    class HappyPath {

        @Test
        @DisplayName("返回占用者身份、停车信息与关联订单全部字段")
        void shouldReturnOccupantDetail() {
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(occupiedSpot());
            when(sysUserMapper.selectById(OCCUPANT_USER_ID)).thenReturn(occupant());
            when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(zone("5.00"));
            when(bizOrderMapper.selectById(ORDER_ID)).thenReturn(order());

            ParkingOccupantVO vo = parkingService.getSpotOccupant(SPOT_ID);

            // 车主身份
            assertThat(vo.getNickname()).isEqualTo("张三");
            assertThat(vo.getUsername()).isEqualTo("zhangsan");
            assertThat(vo.getPhone()).isEqualTo("13800138000");
            assertThat(vo.getEmail()).isEqualTo("zhangsan@example.com");
            // 停车信息：管理员看到完整车牌，不脱敏
            assertThat(vo.getVehicleNo()).isEqualTo("鄂A12345");
            assertThat(vo.getSpotCode()).isEqualTo("A-01");
            assertThat(vo.getStartTime()).isNotNull();
            // 关联订单
            assertThat(vo.getOrderNo()).isEqualTo("P20261216001");
            assertThat(vo.getOrderStatus()).isEqualTo(0);
        }

        @Test
        @DisplayName("已停时长向上取整，不足 1 小时按 1 小时")
        void shouldCeilParkedHours() {
            ParkingSpot spot = occupiedSpot();
            spot.setStartTime(LocalDateTime.now().minusMinutes(10));
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(spot);
            when(sysUserMapper.selectById(OCCUPANT_USER_ID)).thenReturn(occupant());
            when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(zone("5.00"));
            when(bizOrderMapper.selectById(ORDER_ID)).thenReturn(order());

            ParkingOccupantVO vo = parkingService.getSpotOccupant(SPOT_ID);

            assertThat(vo.getParkedHours()).isEqualTo(1);
            assertThat(vo.getEstimatedFee()).isEqualByComparingTo(new BigDecimal("5.00"));
        }

        @Test
        @DisplayName("预估费用与 settleSpot 的计费口径一致（2 小时 30 分 → 3 小时）")
        void shouldMatchSettleSpotFeeCalculation() {
            ParkingSpot spot = occupiedSpot();
            spot.setStartTime(LocalDateTime.now().minusMinutes(150));
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(spot);
            when(sysUserMapper.selectById(OCCUPANT_USER_ID)).thenReturn(occupant());
            when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(zone("6.00"));
            when(bizOrderMapper.selectById(ORDER_ID)).thenReturn(order());

            ParkingOccupantVO vo = parkingService.getSpotOccupant(SPOT_ID);

            assertThat(vo.getParkedHours()).isEqualTo(3);
            assertThat(vo.getEstimatedFee()).isEqualByComparingTo(new BigDecimal("18.00"));
        }
    }

    @Nested
    @DisplayName("边界与异常")
    class EdgeCases {

        @Test
        @DisplayName("车位不存在时抛出 404")
        void shouldRejectMissingSpot() {
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(null);

            assertThatThrownBy(() -> parkingService.getSpotOccupant(SPOT_ID))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.NOT_FOUND);
        }

        @Test
        @DisplayName("空闲车位没有占用者，拒绝查询")
        void shouldRejectFreeSpot() {
            ParkingSpot free = occupiedSpot();
            free.setStatus(0);
            free.setUserId(null);
            free.setVehicleNo(null);
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(free);

            assertThatThrownBy(() -> parkingService.getSpotOccupant(SPOT_ID))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.PARKING_STOCK_EMPTY);
        }

        @Test
        @DisplayName("车位占用但未记录占用者用户ID时拒绝查询")
        void shouldRejectWhenOccupantUnknown() {
            ParkingSpot orphan = occupiedSpot();
            orphan.setUserId(null);
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(orphan);

            assertThatThrownBy(() -> parkingService.getSpotOccupant(SPOT_ID))
                    .isInstanceOf(BizException.class);
        }

        @Test
        @DisplayName("占用者用户已被删除时拒绝查询")
        void shouldRejectWhenOccupantUserMissing() {
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(occupiedSpot());
            when(sysUserMapper.selectById(OCCUPANT_USER_ID)).thenReturn(null);

            assertThatThrownBy(() -> parkingService.getSpotOccupant(SPOT_ID))
                    .isInstanceOf(BizException.class);
        }

        @Test
        @DisplayName("车位模块未初始化时拒绝查询")
        void shouldRejectWhenMapperMissing() {
            ReflectionTestUtils.setField(parkingService, "parkingSpotMapper", null);

            assertThatThrownBy(() -> parkingService.getSpotOccupant(SPOT_ID))
                    .isInstanceOf(BizException.class);
        }
    }

    @Nested
    @DisplayName("关联订单缺失")
    class MissingOrder {

        @Test
        @DisplayName("车位未关联订单号时订单字段留空，不抛错")
        void shouldTolerateNullOrderId() {
            ParkingSpot spot = occupiedSpot();
            spot.setOrderId(null);
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(spot);
            when(sysUserMapper.selectById(OCCUPANT_USER_ID)).thenReturn(occupant());
            when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(zone("5.00"));

            ParkingOccupantVO vo = parkingService.getSpotOccupant(SPOT_ID);

            assertThat(vo.getOrderNo()).isNull();
            assertThat(vo.getOrderStatus()).isNull();
            // 车主与停车信息仍应正常返回
            assertThat(vo.getNickname()).isEqualTo("张三");
            assertThat(vo.getVehicleNo()).isEqualTo("鄂A12345");
        }

        @Test
        @DisplayName("关联订单已被删除时订单字段留空，不抛错")
        void shouldTolerateDeletedOrder() {
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(occupiedSpot());
            when(sysUserMapper.selectById(OCCUPANT_USER_ID)).thenReturn(occupant());
            when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(zone("5.00"));
            when(bizOrderMapper.selectById(ORDER_ID)).thenReturn(null);

            ParkingOccupantVO vo = parkingService.getSpotOccupant(SPOT_ID);

            assertThat(vo.getOrderNo()).isNull();
            assertThat(vo.getNickname()).isEqualTo("张三");
        }

        @Test
        @DisplayName("区域信息缺失时仍返回占用者，费用字段留空而不抛错")
        void shouldTolerateMissingZone() {
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(occupiedSpot());
            when(sysUserMapper.selectById(OCCUPANT_USER_ID)).thenReturn(occupant());
            when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(null);
            when(bizOrderMapper.selectById(ORDER_ID)).thenReturn(order());

            ParkingOccupantVO vo = parkingService.getSpotOccupant(SPOT_ID);

            assertThat(vo.getNickname()).isEqualTo("张三");
            assertThat(vo.getEstimatedFee()).isNull();
        }

        @Test
        @DisplayName("入场时间为空时已停时长与费用留空，不抛错")
        void shouldTolerateMissingStartTime() {
            ParkingSpot spot = occupiedSpot();
            spot.setStartTime(null);
            when(parkingSpotMapper.selectById(SPOT_ID)).thenReturn(spot);
            when(sysUserMapper.selectById(OCCUPANT_USER_ID)).thenReturn(occupant());
            when(parkingSpaceMapper.selectById(ZONE_ID)).thenReturn(zone("5.00"));
            when(bizOrderMapper.selectById(ORDER_ID)).thenReturn(order());

            ParkingOccupantVO vo = parkingService.getSpotOccupant(SPOT_ID);

            assertThat(vo.getParkedHours()).isNull();
            assertThat(vo.getEstimatedFee()).isNull();
        }
    }
}
