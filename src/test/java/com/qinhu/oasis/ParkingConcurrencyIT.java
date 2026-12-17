package com.qinhu.oasis;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.security.JwtUtil;
import com.qinhu.oasis.tourism.dto.BookSpotReq;
import com.qinhu.oasis.tourism.entity.ParkingSpot;
import com.qinhu.oasis.tourism.mapper.BizOrderMapper;
import com.qinhu.oasis.tourism.mapper.ParkingSpaceMapper;
import com.qinhu.oasis.tourism.mapper.ParkingSpotMapper;
import com.qinhu.oasis.tourism.service.ParkingService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 停车车位并发预约集成测试
 * <p>这是风险点1（停车并发空窗）的核心验证：连真实 MySQL，分两个层面验证——</p>
 * <ol>
 *   <li><b>服务层</b>：多线程直接调用真实的 {@link ParkingService#bookSpot}，
 *       验证并发下只有一个线程成功，且失败方的订单确实被事务回滚（不留脏订单）。</li>
 *   <li><b>Mapper 层</b>：验证条件更新语句本身的原子性，作为服务层结论的支撑。</li>
 * </ol>
 * <p>不启动 Web 层，仅加载 Spring 上下文与 Mapper，连本机 qinhu_oasis_test 库。</p>
 *
 * @author AiKiFan
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("停车并发预约集成测试（真实数据库）")
class ParkingConcurrencyIT {

    @Autowired
    private ParkingSpotMapper parkingSpotMapper;

    @Autowired
    private ParkingService parkingService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtUtil jwtUtil;

    /** 每个用例使用独立的车位 ID，避免相互干扰 */
    private static final Long CONCURRENT_SPOT_ID = 900001L;

    @Test
    @DisplayName("Spring 上下文与数据库连接正常，JWT 工具可用")
    void contextLoads() {
        assertThat(parkingSpotMapper).isNotNull();
        assertThat(jwtUtil).isNotNull();
    }

    @Test
    @Sql(statements = {
            "DELETE FROM parking_spot WHERE id = 910001",
            "DELETE FROM biz_order WHERE vehicle_no LIKE 'IT9%'",
            "INSERT INTO parking_spot (id, zone_id, spot_code, status, charger_type, create_time, update_time) "
                    + "VALUES (910001, 910, 'IT-S1', 0, 0, NOW(), NOW())"
    })
    @DisplayName("服务层并发：15 个线程同时调用 bookSpot 抢同一车位，仅 1 个成功且失败订单全部回滚")
    void onlyOneServiceCallCanBookTheSameSpot() throws Exception {
        Long spotId = 910001L;
        int threads = 15;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger(0);
        AtomicInteger failure = new AtomicInteger(0);

        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final long userId = 20000L + i;
                final String vehicleNo = "IT9" + i;
                tasks.add(() -> {
                    ready.countDown();
                    startGate.await(15, TimeUnit.SECONDS);
                    BookSpotReq req = new BookSpotReq();
                    req.setSpotId(spotId);
                    req.setVehicleNo(vehicleNo);
                    try {
                        parkingService.bookSpot(req, userId);
                        success.incrementAndGet();
                    } catch (BizException e) {
                        failure.incrementAndGet();
                    }
                    return null;
                });
            }
            List<java.util.concurrent.Future<Void>> futures = new ArrayList<>();
            tasks.forEach(t -> futures.add(pool.submit(t)));
            assertThat(ready.await(15, TimeUnit.SECONDS)).isTrue();
            startGate.countDown();
            for (var f : futures) {
                f.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(success.get())
                .as("同一车位只允许一个 bookSpot 成功")
                .isEqualTo(1);
        assertThat(failure.get()).isEqualTo(threads - 1);

        // 车位最终只关联一个用户/车牌
        ParkingSpot finalSpot = parkingSpotMapper.selectById(spotId);
        assertThat(finalSpot.getStatus()).isEqualTo(1);
        assertThat(finalSpot.getVehicleNo()).isNotNull();

        // 关键：失败的请求必须整体回滚，不能留下脏订单
        Integer orderCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM biz_order WHERE vehicle_no LIKE 'IT9%'", Integer.class);
        assertThat(orderCount)
                .as("只有成功的那一次预约应留下订单，失败请求的订单必须随事务回滚")
                .isEqualTo(1);
    }

    @Test
    @Sql(statements = {
            "DELETE FROM parking_spot WHERE id = 900001",
            "INSERT INTO parking_spot (id, zone_id, spot_code, status, charger_type, create_time, update_time) "
                    + "VALUES (900001, 900, 'IT-01', 0, 0, NOW(), NOW())"
    })
    @DisplayName("20 个线程争抢同一空闲车位：有且仅有一个成功（防超卖）")
    void onlyOneThreadCanBookTheSameSpot() throws Exception {
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch ready = new CountDownLatch(threads);
        AtomicInteger successCount = new AtomicInteger(0);

        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final long userId = 1000L + i;
                tasks.add(() -> {
                    ready.countDown();
                    startGate.await(10, TimeUnit.SECONDS);
                    // 模拟 bookSpot 的关键写入：条件更新，仅当 status=0 时生效
                    int affected = parkingSpotMapper.updateSpotConditionally(
                            CONCURRENT_SPOT_ID, 0, 1,
                            "鄂A" + userId, userId, userId, LocalDateTime.now());
                    if (affected == 1) {
                        successCount.incrementAndGet();
                    }
                    return null;
                });
            }

            List<java.util.concurrent.Future<Void>> futures = new ArrayList<>();
            tasks.forEach(t -> futures.add(pool.submit(t)));

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            startGate.countDown();   // 同时放行，制造真实并发
            for (var f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        // 核心断言：无论多少线程同时抢，成功者必须恰好为 1
        assertThat(successCount.get())
                .as("同一车位并发预约只允许一个请求成功，否则就是超卖")
                .isEqualTo(1);

        ParkingSpot finalState = parkingSpotMapper.selectById(CONCURRENT_SPOT_ID);
        assertThat(finalState.getStatus()).isEqualTo(1);
        assertThat(finalState.getUserId()).isNotNull();
        assertThat(finalState.getVehicleNo()).isNotNull();
    }

    @Test
    @Sql(statements = {
            "DELETE FROM parking_spot WHERE id = 900002",
            "INSERT INTO parking_spot (id, zone_id, spot_code, status, charger_type, create_time, update_time) "
                    + "VALUES (900002, 900, 'IT-02', 1, 0, NOW(), NOW())"
    })
    @DisplayName("车位已被占用时条件更新影响行数为 0（不会重复占用）")
    void conditionalUpdateFailsWhenSpotAlreadyOccupied() {
        int affected = parkingSpotMapper.updateSpotConditionally(
                900002L, 0, 1, "鄂A99999", 9999L, 9999L, LocalDateTime.now());

        assertThat(affected).isZero();
    }

    @Test
    @Sql(statements = {
            "DELETE FROM parking_spot WHERE id = 900003",
            "INSERT INTO parking_spot (id, zone_id, spot_code, status, charger_type, create_time, update_time) "
                    + "VALUES (900003, 900, 'IT-03', 0, 0, NOW(), NOW())"
    })
    @DisplayName("按区域查询车位返回数据库中的真实记录")
    void shouldQuerySpotsByZone() {
        List<ParkingSpot> spots = parkingSpotMapper.selectByZoneId(900L);

        assertThat(spots).isNotEmpty();
        assertThat(spots).anyMatch(s -> s.getId().equals(900003L));
    }

    @Test
    @Sql(statements = {
            "DELETE FROM parking_spot WHERE id = 900004",
            "INSERT INTO parking_spot (id, zone_id, spot_code, status, charger_type, vehicle_no, "
                    + "create_time, update_time) "
                    + "VALUES (900004, 900, 'IT-04', 1, 0, '鄂ATEST1', NOW(), NOW())"
    })
    @DisplayName("按车牌查询已占用车位：用于重复预约校验")
    void shouldFindOccupiedSpotByVehicleNo() {
        ParkingSpot found = parkingSpotMapper.selectOccupiedByVehicleNo("鄂ATEST1");

        assertThat(found).isNotNull();
        assertThat(found.getId()).isEqualTo(900004L);
        assertThat(found.getStatus()).isEqualTo(1);
    }

    @Test
    @Sql(statements = {
            "DELETE FROM parking_spot WHERE id = 900005",
            "INSERT INTO parking_spot (id, zone_id, spot_code, status, charger_type, vehicle_no, user_id, "
                    + "start_time, create_time, update_time) "
                    + "VALUES (900005, 900, 'IT-05', 1, 0, '鄂ASETTLE', 5000, NOW(), NOW(), NOW())"
    })
    @DisplayName("并发结算防护：10 个线程同时结算同一车位，只有 1 个能重置成功")
    void onlyOneThreadCanSettleTheSameSpot() throws Exception {
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch ready = new CountDownLatch(threads);
        AtomicInteger successCount = new AtomicInteger(0);

        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                tasks.add(() -> {
                    ready.countDown();
                    startGate.await(10, TimeUnit.SECONDS);
                    // 模拟 settleSpot 的关键写入：条件重置，仅当 status=1 时生效
                    int affected = parkingSpotMapper.resetSpotConditionally(900005L);
                    if (affected == 1) {
                        successCount.incrementAndGet();
                    }
                    return null;
                });
            }
            List<java.util.concurrent.Future<Void>> futures = new ArrayList<>();
            tasks.forEach(t -> futures.add(pool.submit(t)));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            startGate.countDown();
            for (var f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(successCount.get())
                .as("同一车位并发结算只允许一个请求成功，否则会重复计费")
                .isEqualTo(1);

        ParkingSpot finalState = parkingSpotMapper.selectById(900005L);
        assertThat(finalState.getStatus()).isZero();
        assertThat(finalState.getVehicleNo()).isNull();
        assertThat(finalState.getUserId()).isNull();
    }

    @Test
    @Sql(statements = {
            "DELETE FROM parking_spot WHERE id = 900006",
            "INSERT INTO parking_spot (id, zone_id, spot_code, status, charger_type, vehicle_no, user_id, "
                    + "start_time, create_time, update_time) "
                    + "VALUES (900006, 900, 'IT-06', 2, 0, '鄂AOVERTIME', 5001, NOW(), NOW(), NOW())"
    })
    @DisplayName("超时车位(status=2)可被条件重置：回归防护，防止并发防护锁死超时车位")
    void overtimeSpotCanStillBeSettled() {
        int affected = parkingSpotMapper.resetSpotConditionally(900006L);

        assertThat(affected)
                .as("status=2 的超时车位必须能结算，否则用户永远无法离场")
                .isEqualTo(1);

        ParkingSpot freed = parkingSpotMapper.selectById(900006L);
        assertThat(freed.getStatus()).isZero();
    }

    @Test
    @DisplayName("车牌未被占用时返回 null，允许预约")
    void shouldReturnNullForFreeVehicleNo() {
        assertThat(parkingSpotMapper.selectOccupiedByVehicleNo("鄂ANOTEXIST")).isNull();
    }
}
