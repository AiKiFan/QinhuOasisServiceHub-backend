package com.qinhu.oasis.tourism.service;

import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.sys.mapper.SysUserMapper;
import com.qinhu.oasis.tourism.dto.ParkingSpotVO;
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

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 车位列表的隐私字段过滤 — 单元测试
 *
 * <p>车位列表接口允许匿名访问，因此<b>不能</b>把他人车位的车牌号、车主用户 ID、
 * 入场时间下发出去。这些字段只在「该车位属于当前请求者本人」时才返回，
 * 否则前端的脱敏只是显示层遮蔽，直接调接口即可拿到明文。</p>
 *
 * <p>注意不能用"按角色"过滤：普通用户点自己的车位需要 {@code startTime} 算费用、
 * 需要 {@code userId} 判断归属、需要 {@code vehicleNo} 显示，全删会弄坏结算流程。</p>
 *
 * @author AiKiFan
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ParkingService 车位列表隐私字段过滤")
class ParkingSpotPrivacyTest {

    private static final Long ZONE_ID = 1L;
    private static final Long ME = 100L;
    private static final Long SOMEONE_ELSE = 200L;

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

    private ParkingSpot spot(Long id, String code, int status, Long ownerId, String plate) {
        ParkingSpot s = new ParkingSpot();
        s.setId(id);
        s.setZoneId(ZONE_ID);
        s.setSpotCode(code);
        s.setStatus(status);
        s.setChargerType(0);
        s.setUserId(ownerId);
        s.setVehicleNo(plate);
        s.setStartTime(status == 0 ? null : LocalDateTime.now().minusHours(1));
        return s;
    }

    /** 一个区域里同时有：空闲车位、自己的车位、他人的车位 */
    private void givenMixedZone() {
        when(parkingSpotMapper.selectByZoneId(ZONE_ID)).thenReturn(List.of(
                spot(1L, "A-01", 0, null, null),
                spot(2L, "A-02", 1, ME, "鄂AMINE"),
                spot(3L, "A-03", 1, SOMEONE_ELSE, "鄂AOTHER")
        ));
    }

    private ParkingSpotVO findByCode(List<ParkingSpotVO> list, String code) {
        return list.stream().filter(v -> code.equals(v.getSpotCode())).findFirst().orElseThrow();
    }

    @Nested
    @DisplayName("匿名请求（未登录）")
    class Anonymous {

        @Test
        @DisplayName("不返回任何车位的车牌号（这是本次修复的核心）")
        void shouldNotLeakAnyPlate() {
            givenMixedZone();

            List<ParkingSpotVO> result = parkingService.getZoneSpots(ZONE_ID, null);

            assertThat(result).hasSize(3);
            assertThat(result).allSatisfy(vo -> assertThat(vo.getVehicleNo()).isNull());
        }

        @Test
        @DisplayName("不返回任何车位的车主用户ID与入场时间")
        void shouldNotLeakOwnerIdAndStartTime() {
            givenMixedZone();

            List<ParkingSpotVO> result = parkingService.getZoneSpots(ZONE_ID, null);

            assertThat(result).allSatisfy(vo -> {
                assertThat(vo.getUserId()).isNull();
                assertThat(vo.getStartTime()).isNull();
            });
        }

        @Test
        @DisplayName("仍返回渲染车位网格所需的非隐私字段")
        void shouldStillReturnNonSensitiveFields() {
            givenMixedZone();

            List<ParkingSpotVO> result = parkingService.getZoneSpots(ZONE_ID, null);

            ParkingSpotVO mine = findByCode(result, "A-02");
            assertThat(mine.getId()).isEqualTo(2L);
            assertThat(mine.getZoneId()).isEqualTo(ZONE_ID);
            assertThat(mine.getStatus()).isEqualTo(1);
            assertThat(mine.getChargerType()).isEqualTo(0);
        }
    }

    @Nested
    @DisplayName("已登录请求")
    class Authenticated {

        @Test
        @DisplayName("自己的车位保留车牌、车主ID与入场时间（结算流程依赖）")
        void shouldReturnOwnSpotFields() {
            givenMixedZone();

            List<ParkingSpotVO> result = parkingService.getZoneSpots(ZONE_ID, ME);

            ParkingSpotVO mine = findByCode(result, "A-02");
            assertThat(mine.getUserId()).isEqualTo(ME);
            assertThat(mine.getVehicleNo()).isEqualTo("鄂AMINE");
            assertThat(mine.getStartTime()).isNotNull();
        }

        @Test
        @DisplayName("他人的车位仍不下发车牌、车主ID与入场时间")
        void shouldNotReturnOtherSpotFields() {
            givenMixedZone();

            List<ParkingSpotVO> result = parkingService.getZoneSpots(ZONE_ID, ME);

            ParkingSpotVO other = findByCode(result, "A-03");
            assertThat(other.getUserId()).isNull();
            assertThat(other.getVehicleNo()).isNull();
            assertThat(other.getStartTime()).isNull();
            // 但状态要保留，否则前端无法显示「已占用」
            assertThat(other.getStatus()).isEqualTo(1);
            assertThat(other.getSpotCode()).isEqualTo("A-03");
        }

        @Test
        @DisplayName("空闲车位本就没有占用者信息")
        void shouldHaveNoFieldsForFreeSpot() {
            givenMixedZone();

            List<ParkingSpotVO> result = parkingService.getZoneSpots(ZONE_ID, ME);

            ParkingSpotVO free = findByCode(result, "A-01");
            assertThat(free.getVehicleNo()).isNull();
            assertThat(free.getUserId()).isNull();
            assertThat(free.getStatus()).isZero();
        }
    }

    @Nested
    @DisplayName("边界")
    class EdgeCases {

        @Test
        @DisplayName("车位模块未初始化时返回空列表")
        void shouldReturnEmptyWhenMapperMissing() {
            ReflectionTestUtils.setField(parkingService, "parkingSpotMapper", null);

            assertThat(parkingService.getZoneSpots(ZONE_ID, ME)).isEmpty();
        }

        @Test
        @DisplayName("区域无车位时返回空列表")
        void shouldReturnEmptyForEmptyZone() {
            when(parkingSpotMapper.selectByZoneId(ZONE_ID)).thenReturn(List.of());

            assertThat(parkingService.getZoneSpots(ZONE_ID, ME)).isEmpty();
        }
    }
}
