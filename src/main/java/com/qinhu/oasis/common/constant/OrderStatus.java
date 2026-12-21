package com.qinhu.oasis.common.constant;

/**
 * 订单状态常量
 * <p>译员订单：PENDING → WAITING_SERVICE → IN_PROGRESS → COMPLETED；
 * 待接单可直接取消，接单六小时内可直接取消，之后经 CANCEL_PENDING 协商取消。</p>
 * <p>退款状态 5/6 为预留值；停车订单仍复用 0 至 4 状态。</p>
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
public final class OrderStatus {

    private OrderStatus() {}

    /** 待接单 / 待支付 */
    public static final int PENDING = 0;
    /** 已接单 / 已支付（停车等旧业务别名） */
    public static final int ACCEPTED = 1;
    /** 译员待服务 */
    public static final int WAITING_SERVICE = ACCEPTED;
    /** 进行中 / 使用中 */
    public static final int IN_PROGRESS = 2;
    /** 已完成 */
    public static final int COMPLETED = 3;
    /** 已取消 */
    public static final int CANCELLED = 4;
    /** 退款中 */
    public static final int REFUNDING = 5;
    /** 已退款 */
    public static final int REFUNDED = 6;
    /** 译员取消申请挂起，等待对方处理 */
    public static final int CANCEL_PENDING = 7;
}
