package com.qinhu.oasis.tourism.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 车位占用者详情视图对象（仅管理员可见）
 * <p>包含占用者个人身份信息（PII），因此只允许通过管理员专用接口返回，
 * 不可内嵌进匿名可访问的车位列表接口。</p>
 *
 * @author AiKiFan
 * @date 2026-12-16
 */
@Data
public class ParkingOccupantVO {

    // ── 车位信息 ──
    /** 车位 ID */
    private Long spotId;
    /** 车位编号，如 A-01 */
    private String spotCode;
    /** 完整车牌号（管理员场景不脱敏） */
    private String vehicleNo;

    // ── 停车信息 ──
    /** 入场时间 */
    private LocalDateTime startTime;
    /** 预计离场时间 */
    private LocalDateTime plannedEndTime;
    /** 已停时长（小时，向上取整，不足 1 小时按 1 小时）；入场时间缺失时为 null */
    private Integer parkedHours;
    /** 当前预估费用（按已停时长与区域费率计算）；费率或入场时间缺失时为 null */
    private BigDecimal estimatedFee;

    // ── 占用者身份 ──
    /** 占用者用户 ID */
    private Long userId;
    /** 昵称 */
    private String nickname;
    /** 登录用户名 */
    private String username;
    /** 手机号 */
    private String phone;
    /** 邮箱 */
    private String email;

    // ── 关联订单 ──
    /** 订单号；车位未关联订单时为 null */
    private String orderNo;
    /** 订单状态（参见 {@link com.qinhu.oasis.common.constant.OrderStatus}）；无订单时为 null */
    private Integer orderStatus;
    /** 订单应付金额 */
    private BigDecimal totalAmount;
    /** 订单实付金额 */
    private BigDecimal paidAmount;
}
