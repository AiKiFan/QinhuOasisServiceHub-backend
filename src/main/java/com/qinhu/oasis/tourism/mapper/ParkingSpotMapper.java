package com.qinhu.oasis.tourism.mapper;

import com.qinhu.oasis.tourism.entity.ParkingSpot;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 车位数据访问层
 *
 * @author AiKiFan
 * @date 2026-05-15
 */
public interface ParkingSpotMapper {

 /**
 * 根据ID查询车位
 */
 ParkingSpot selectById(@Param("id") Long id);

 /**
 * 查询某区域所有车位
 */
 List<ParkingSpot> selectByZoneId(@Param("zoneId") Long zoneId);

 /**
 * 查询所有超时车位（status=2）
 */
 List<ParkingSpot> selectAllOvertime();

 /**
 * 查询所有已占用车位（status=1）
 */
 List<ParkingSpot> selectAllOccupied();

 /**
 * 条件重置车位为空闲：仅当车位仍处于「已占用(1) 或 超时(2)」时才重置
 * <p>结算（settleSpot）的并发兜底。与 {@link #updateSpotConditionally} 同理：
 * 双击或并发结算时，数据库层保证只有第一个请求能把车位重置成功，
 * 避免同一车位被重复结算、订单被重复计费。</p>
 * <p>状态条件必须是 IN (1,2) 而非 = 1：结算契约允许结算超时车位。</p>
 *
 * @param id 车位 ID
 * @return 受影响行数，0 表示车位已被并发请求抢先释放
 */
 int resetSpotConditionally(@Param("id") Long id);

 /**
 * 条件更新：仅当车位当前状态等于 {@code expectedStatus} 时才占用，实现乐观并发控制
 * <p>用于堵住"分布式锁释放早于事务提交"造成的并发窗口：即使两个请求都通过了
 * 前置状态检查，数据库层也只有一方能更新成功（影响行数为 1），另一方影响行数为 0。</p>
 *
 * @param id             车位 ID
 * @param expectedStatus 期望的原状态（空闲为 0）
 * @param status         目标状态（占用为 1）
 * @param vehicleNo      车牌号
 * @param userId         预约用户 ID
 * @param orderId        关联订单 ID
 * @param startTime      入场时间
 * @return 受影响行数，0 表示车位已被他人抢占
 */
 int updateSpotConditionally(@Param("id") Long id,
 @Param("expectedStatus") Integer expectedStatus,
 @Param("status") Integer status,
 @Param("vehicleNo") String vehicleNo,
 @Param("userId") Long userId,
 @Param("orderId") Long orderId,
 @Param("startTime") java.time.LocalDateTime startTime);

 /**
 * 统计某区域空闲车位数量
 */
 int countFreeByZone(@Param("zoneId") Long zoneId);

 /**
 * 根据车牌号查询已占用的车位（status=1或2）
 */
 ParkingSpot selectOccupiedByVehicleNo(@Param("vehicleNo") String vehicleNo);
}