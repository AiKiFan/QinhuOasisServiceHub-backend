package com.qinhu.oasis.tourism.service.impl;

import cn.hutool.core.lang.Snowflake;
import cn.hutool.core.util.IdUtil;
import com.qinhu.oasis.common.constant.OrderStatus;
import com.qinhu.oasis.common.constant.OrderType;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.sys.entity.SysUser;
import com.qinhu.oasis.sys.mapper.SysUserMapper;
import com.qinhu.oasis.tourism.dto.BookSpotReq;
import com.qinhu.oasis.tourism.dto.ParkingOccupantVO;
import com.qinhu.oasis.tourism.dto.ParkingSpotVO;
import com.qinhu.oasis.tourism.dto.ZoneVO;
import com.qinhu.oasis.tourism.entity.BizOrder;
import com.qinhu.oasis.tourism.entity.ParkingSpace;
import com.qinhu.oasis.tourism.mapper.BizOrderMapper;
import com.qinhu.oasis.tourism.mapper.ParkingSpaceMapper;
import com.qinhu.oasis.tourism.service.ParkingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 车位预约业务服务实现（按车位预约新版）
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ParkingServiceImpl implements ParkingService {

 private static final Snowflake SNOWFLAKE = IdUtil.createSnowflake(1, 1);

 /** 分布式锁 Key 前缀 */
 private static final String LOCK_KEY_PREFIX = "parking:lock:";
 /** 锁持有超时时间（秒） */
 private static final long LOCK_TIMEOUT_SECONDS = 5L;

 /** 车位状态：空闲 */
 private static final int SPOT_STATUS_FREE = 0;
 /** 车位状态：已占用 */
 private static final int SPOT_STATUS_OCCUPIED = 1;

 private final ParkingSpaceMapper parkingSpaceMapper;
 private final BizOrderMapper bizOrderMapper;
 private final StringRedisTemplate stringRedisTemplate;
 private final I18nUtil i18nUtil;
 private final SysUserMapper sysUserMapper;

 @org.springframework.beans.factory.annotation.Autowired(required = false)
 private com.qinhu.oasis.tourism.mapper.ParkingSpotMapper parkingSpotMapper;

 @Override
 public List<ZoneVO> listZones() {
 return parkingSpaceMapper.selectAll().stream().map(s -> {
 ZoneVO vo = new ZoneVO();
 vo.setId(s.getId());
 vo.setZoneName(s.getZoneName());
 vo.setZoneNameEn(s.getZoneNameEn());
 vo.setZoneCode(s.getZoneCode());
 vo.setHourlyRate(s.getHourlyRate());
 vo.setLocationDesc(s.getLocationDesc());
 vo.setStatus(s.getStatus());
 return vo;
 }).collect(Collectors.toList());
 }

 @Override
 public List<ParkingSpotVO> getZoneSpots(Long zoneId, Long requesterId) {
 if (parkingSpotMapper == null) return List.of();
 List<com.qinhu.oasis.tourism.entity.ParkingSpot> spots = parkingSpotMapper.selectByZoneId(zoneId);
 return spots.stream()
 .map(s -> toSpotVO(s, requesterId))
 .collect(Collectors.toList());
 }

 @Override
 @Transactional(rollbackFor = Exception.class)
 public ParkingSpotVO bookSpot(BookSpotReq req, Long userId) {
 if (parkingSpotMapper == null) throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg("parking.module.unavailable"));

 com.qinhu.oasis.tourism.entity.ParkingSpot spot = parkingSpotMapper.selectById(req.getSpotId());
 if (spot == null) throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
 if (spot.getStatus() != 0) throw new BizException(ResultCode.PARKING_STOCK_EMPTY, i18nUtil.msg(ResultCode.PARKING_STOCK_EMPTY));

 // 检查车牌号是否已占用其他车位
 com.qinhu.oasis.tourism.entity.ParkingSpot existingSpot = parkingSpotMapper.selectOccupiedByVehicleNo(req.getVehicleNo());
 if (existingSpot != null) throw new BizException(ResultCode.PARKING_VEHICLE_DUPLICATE, i18nUtil.msg(ResultCode.PARKING_VEHICLE_DUPLICATE));

 // 分布式锁（针对具体车位）
 String lockKey = LOCK_KEY_PREFIX + "spot:" + req.getSpotId();
 Boolean acquired = stringRedisTemplate.opsForValue()
 .setIfAbsent(lockKey, "1", LOCK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
 if (Boolean.FALSE.equals(acquired)) throw new BizException(ResultCode.PARKING_STOCK_EMPTY, i18nUtil.msg("parking.busy"));

 try {
 LocalDateTime now = LocalDateTime.now();

 // 生成订单（入场时 totalAmount=0，离场时计算实际费用）
 BizOrder order = new BizOrder();
 order.setOrderNo(SNOWFLAKE.nextIdStr());
 order.setOrderType(OrderType.PARKING);
 order.setUserId(userId);
 order.setParkingSpaceId(spot.getZoneId());
 order.setVehicleNo(req.getVehicleNo());
 order.setStartTime(now);
 order.setEndTime(now);
 order.setTotalAmount(BigDecimal.ZERO);
 order.setPaidAmount(BigDecimal.ZERO);
 order.setStatus(OrderStatus.PENDING);
 bizOrderMapper.insert(order);

 // 条件更新车位状态为已占用：仅当仍为空闲(status=0)时才成功
 // 这是防止并发超卖的关键兜底——分布式锁在事务提交前于 finally 中释放，
 // 存在并发窗口；数据库层的乐观条件更新保证同一车位只有一个请求能写入成功。
 int affected = parkingSpotMapper.updateSpotConditionally(
 req.getSpotId(), SPOT_STATUS_FREE, SPOT_STATUS_OCCUPIED,
 req.getVehicleNo(), userId, order.getId(), now);
 if (affected == 0) {
 // 车位已被他人抢占，抛异常触发事务回滚（本次订单随之回滚）
 throw new BizException(ResultCode.PARKING_STOCK_EMPTY, i18nUtil.msg("parking.spot.occupied"));
 }

 return toSpotVO(parkingSpotMapper.selectById(req.getSpotId()));
 } finally {
 stringRedisTemplate.delete(lockKey);
 }
 }

 @Override
 @Transactional(rollbackFor = Exception.class)
 public ParkingSpotVO settleSpot(Long spotId, Long userId) {
 if (parkingSpotMapper == null) throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg("parking.module.unavailable"));

 com.qinhu.oasis.tourism.entity.ParkingSpot spot = parkingSpotMapper.selectById(spotId);
 if (spot == null) throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
 if (spot.getStatus() == 0) throw new BizException(ResultCode.PARKING_STOCK_EMPTY, i18nUtil.msg("parking.spot.already.free"));

 // 权限验证：只能结算自己预约的车位
 if (spot.getUserId() == null || !spot.getUserId().equals(userId)) {
 throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg("parking.settle.forbidden"));
 }

 // 计算实际时长与费用（向上取整，不足1小时按1小时算）
 LocalDateTime actualEnd = LocalDateTime.now();
 int hours = calcParkedHours(spot.getStartTime(), actualEnd);
 BigDecimal totalFee = calcFee(spot.getZoneId(), hours);
 if (totalFee == null) {
 throw new BizException(ResultCode.PARKING_RATE_NOT_CONFIGURED,
 i18nUtil.msg(ResultCode.PARKING_RATE_NOT_CONFIGURED));
 }

 // 条件重置车位为空闲：仅当车位仍处于占用(status=1)时才成功。
 // 这是防重复结算的数据库层兜底——分布式锁在事务提交前释放，
 // 双击或并发结算时只有第一个请求能把车位重置成功，其余影响行数为 0。
 // 必须放在订单结算之前：只有真正抢到"释放权"的请求才允许改订单金额与状态。
 int released = parkingSpotMapper.resetSpotConditionally(spotId);
 if (released == 0) {
 throw new BizException(ResultCode.PARKING_STOCK_EMPTY, i18nUtil.msg("parking.spot.released"));
 }

 // 条件结算关联订单：写回 end_time、total_amount、paid_amount 与完成状态。
 // 订单条件更新失败时抛异常，由事务回滚前面的车位释放。
 if (spot.getOrderId() != null) {
 int orderUpdated = bizOrderMapper.settleParkingOrder(
 spot.getOrderId(), actualEnd, totalFee, totalFee);
 if (orderUpdated == 0) {
 throw new BizException(ResultCode.ORDER_STATUS_INVALID,
 i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
 }
 }

 ParkingSpotVO vo = toSpotVO(parkingSpotMapper.selectById(spotId));
 vo.setTotalAmount(totalFee);
 vo.setNormalFee(totalFee);
 vo.setOvertimeFee(BigDecimal.ZERO);
 vo.setNormalHours((double) hours);
 vo.setOvertimeHours(0.0);
 return vo;
 }

 @Override
 public ParkingOccupantVO getSpotOccupant(Long spotId) {
 if (parkingSpotMapper == null) throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg("parking.module.unavailable"));

 com.qinhu.oasis.tourism.entity.ParkingSpot spot = parkingSpotMapper.selectById(spotId);
 if (spot == null) throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
 // 空闲车位没有占用者
 if (spot.getStatus() == null || spot.getStatus() == SPOT_STATUS_FREE) {
 throw new BizException(ResultCode.PARKING_STOCK_EMPTY, i18nUtil.msg("parking.occupant.none"));
 }
 if (spot.getUserId() == null) {
 throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg("parking.occupant.user.missing"));
 }

 SysUser occupant = sysUserMapper.selectById(spot.getUserId());
 if (occupant == null) {
 throw new BizException(ResultCode.USER_NOT_EXIST, i18nUtil.msg(ResultCode.USER_NOT_EXIST));
 }

 ParkingOccupantVO vo = new ParkingOccupantVO();
 vo.setSpotId(spot.getId());
 vo.setSpotCode(spot.getSpotCode());
 vo.setVehicleNo(spot.getVehicleNo());
 vo.setStartTime(spot.getStartTime());
 vo.setPlannedEndTime(spot.getPlannedEndTime());

 // 占用者身份
 vo.setUserId(occupant.getId());
 vo.setNickname(occupant.getNickname());
 vo.setUsername(occupant.getUsername());
 vo.setPhone(occupant.getPhone());
 vo.setEmail(occupant.getEmail());

 // 停车时长与预估费用：任一前置数据缺失都留空，不阻断整体查询
 if (spot.getStartTime() != null) {
 int hours = calcParkedHours(spot.getStartTime(), LocalDateTime.now());
 vo.setParkedHours(hours);
 vo.setEstimatedFee(calcFee(spot.getZoneId(), hours));
 }

 // 关联订单：可能不存在（未落单或被软删），此时订单字段留空而非报错
 if (spot.getOrderId() != null) {
 BizOrder order = bizOrderMapper.selectById(spot.getOrderId());
 if (order != null) {
 vo.setOrderNo(order.getOrderNo());
 vo.setOrderStatus(order.getStatus());
 vo.setTotalAmount(order.getTotalAmount());
 vo.setPaidAmount(order.getPaidAmount());
 }
 }

 return vo;
 }

 // ───────────── 私有辅助方法 ─────────────

 /**
 * 计算已停时长（小时，向上取整，不足 1 小时按 1 小时）
 * <p>抽取自 settleSpot，管理员详情与结算共用同一口径，避免两处实现漂移。</p>
 *
 * @param start 入场时间
 * @param end   截止时间
 * @return 计费小时数
 */
 private int calcParkedHours(LocalDateTime start, LocalDateTime end) {
 if (start == null) return 0;
 long minutes = ChronoUnit.MINUTES.between(start, end);
 int hours = (int) Math.ceil(minutes / 60.0);
 return Math.max(hours, 1);
 }

 /**
 * 按区域费率与小时数计算费用
 *
 * @param zoneId 区域 ID
 * @param hours  计费小时数
 * @return 费用；区域不存在或未配置费率时返回 null
 */
 private BigDecimal calcFee(Long zoneId, int hours) {
 ParkingSpace space = parkingSpaceMapper.selectById(zoneId);
 if (space == null || space.getHourlyRate() == null) return null;
 return space.getHourlyRate().multiply(BigDecimal.valueOf(hours));
 }

 /**
 * 转换为车位 VO，并按归属过滤隐私字段
 *
 * <p>车位列表接口允许匿名访问。车牌号、车主用户 ID、入场时间属于占用者的
 * 个人信息，只有在该车位归属当前请求者时才下发；否则前端的脱敏只是显示层
 * 遮蔽，直接调接口仍能拿到明文。</p>
 *
 * <p>注意过滤依据是<b>归属</b>而非角色：普通用户结算自己的车位时，
 * 需要 startTime 计算时长与费用、需要 vehicleNo 展示车牌，一并剔除会弄坏结算。</p>
 *
 * @param spot        车位实体
 * @param requesterId 当前请求者用户 ID，未登录为 null
 * @return 过滤后的车位 VO
 */
 private ParkingSpotVO toSpotVO(com.qinhu.oasis.tourism.entity.ParkingSpot spot, Long requesterId) {
 ParkingSpotVO vo = toSpotVO(spot);
 boolean isOwnSpot = requesterId != null
 && spot.getUserId() != null
 && requesterId.equals(spot.getUserId());
 if (!isOwnSpot) {
 vo.setVehicleNo(null);
 vo.setUserId(null);
 vo.setStartTime(null);
 vo.setPlannedEndTime(null);
 vo.setActualEndTime(null);
 }
 return vo;
 }

 private ParkingSpotVO toSpotVO(com.qinhu.oasis.tourism.entity.ParkingSpot spot) {
 ParkingSpotVO vo = new ParkingSpotVO();
 vo.setId(spot.getId());
 vo.setZoneId(spot.getZoneId());
 vo.setSpotCode(spot.getSpotCode());
 vo.setStatus(spot.getStatus());
 vo.setChargerType(spot.getChargerType());
 vo.setVehicleNo(spot.getVehicleNo());
 vo.setUserId(spot.getUserId());
 vo.setStartTime(spot.getStartTime());
 vo.setPlannedEndTime(spot.getPlannedEndTime());
 vo.setActualEndTime(spot.getActualEndTime());
 return vo;
 }
}