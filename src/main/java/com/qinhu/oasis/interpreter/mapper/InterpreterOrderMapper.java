package com.qinhu.oasis.interpreter.mapper;

import com.qinhu.oasis.interpreter.dto.InterpreterOrderVO;
import com.qinhu.oasis.tourism.entity.BizOrder;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 翻译服务订单数据访问层（MyBatis Mapper），对应 mapper/interpreter/InterpreterOrderMapper.xml
 * <p>操作的底层表仍为 biz_order，通过 order_type=1 与车位订单区分</p>
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
public interface InterpreterOrderMapper {

    /**
     * 插入翻译服务订单，自动回填主键 ID
     *
     * @param order 订单实体（order_type=1）
     * @return 受影响行数
     */
    int insert(BizOrder order);

    /**
     * 根据 ID 查询订单（排除软删除）
     *
     * @param id 订单 ID
     * @return 订单实体，不存在时返回 null
     */
    BizOrder selectById(Long id);

    /**
     * 按订单 ID 查询完整 VO（含 profileId、isCommented、reviewCreateTime 等），用于订单详情
     * <p>直接按主键单条查询，不受列表分页窗口（如最近 100 单）限制。</p>
     *
     * @param orderId 订单 ID
     * @return 订单 VO，不存在或非译员订单时返回 null
     */
    InterpreterOrderVO selectVOById(@Param("orderId") Long orderId);

    /**
     * 分页查询用户（游客侧）翻译服务订单列表
     *
     * @param userId 游客用户 ID
     * @param offset 分页偏移量
     * @param size   每页条数
     * @return 订单 VO 列表
     */
    List<InterpreterOrderVO> selectByUserId(@Param("userId") Long userId,
                                            @Param("offset") int offset,
                                            @Param("size") int size);

    /**
     * 统计用户的翻译订单总数
     *
     * @param userId 用户 ID
     * @return 总数
     */
    long countByUserId(@Param("userId") Long userId);

    /**
     * 分页查询译员侧订单列表（按 interpreter_id 过滤）
     *
     * @param interpreterId 译员用户 ID
     * @param offset        分页偏移量
     * @param size          每页条数
     * @return 订单 VO 列表
     */
    List<InterpreterOrderVO> selectByInterpreterId(@Param("interpreterId") Long interpreterId,
                                                   @Param("offset") int offset,
                                                   @Param("size") int size);

    /**
     * 统计译员的翻译订单总数
     *
     * @param interpreterId 译员用户 ID
     * @return 总数
     */
    long countByInterpreterId(@Param("interpreterId") Long interpreterId);

    /** 在数据库中按状态筛选后再分页，避免只过滤当前页导致结果遗漏。 */
    List<InterpreterOrderVO> selectByInterpreterIdAndStatus(@Param("interpreterId") Long interpreterId,
                                                             @Param("status") Integer status,
                                                             @Param("offset") int offset,
                                                             @Param("size") int size);

    long countByInterpreterIdAndStatus(@Param("interpreterId") Long interpreterId,
                                       @Param("status") Integer status);

    /**
     * 统计译员名下未完成的翻译订单数（待接单/待服务/服务中/取消待确认）
     *
     * @param interpreterId 译员用户 ID
     * @return 未完成订单总数
     */
    long countActiveByInterpreterId(@Param("interpreterId") Long interpreterId);

    /**
     * 更新订单状态
     *
     * @param id     订单 ID
     * @param status 目标状态（参见 OrderStatus）
     * @return 受影响行数
     */
    int updateStatus(@Param("id") Long id, @Param("status") Integer status);

    /**
     * 译员接单：设置 interpreter_id 并将状态改为 ACCEPTED
     *
     * @param id            订单 ID
     * @param interpreterId 接单译员的用户 ID
     * @param status        目标状态（OrderStatus.ACCEPTED）
     * @return 受影响行数
     */
    int acceptOrder(@Param("id") Long id,
                    @Param("interpreterId") Long interpreterId,
                    @Param("status") Integer status);

    /**
     * 条件接单：仅当订单当前状态等于 {@code expectedStatus} 时才允许接单
     * <p>并发兜底。前置查询与写库之间存在窗口，两个并发请求可能都读到 PENDING，
     * 数据库层条件更新保证只有第一个能成功，防止重复接单或覆盖他人写入的状态。</p>
     *
     * @param id             订单 ID
     * @param interpreterId  接单译员的用户 ID
     * @param status         目标状态（OrderStatus.ACCEPTED）
     * @param expectedStatus 期望的原状态（OrderStatus.PENDING）
     * @return 受影响行数，0 表示订单状态已被并发请求改变
     */
    int acceptOrderConditionally(@Param("id") Long id,
                                 @Param("interpreterId") Long interpreterId,
                                 @Param("status") Integer status,
                                 @Param("expectedStatus") Integer expectedStatus);

    /**
     * 条件取消：仅当订单当前状态等于 {@code expectedStatus} 时才允许取消
     * <p>不允许无条件下 {@code status = CANCELLED}，否则译员接单与游客取消并发时，
     * 后写的一方会覆盖先写的一方，导致已接单订单被静默取消。</p>
     *
     * @param id             订单 ID
     * @param status         目标状态（OrderStatus.CANCELLED）
     * @param cancelledBy    取消方标识：user / interpreter
     * @param cancelReason   取消原因
     * @param expectedStatus 取消时的原状态（0 或 1）
     * @return 受影响行数，0 表示订单状态已被并发请求改变
     */
    int cancelOrderConditionally(@Param("id") Long id,
                                 @Param("status") Integer status,
                                 @Param("cancelledBy") String cancelledBy,
                                 @Param("cancelReason") String cancelReason,
                                 @Param("expectedStatus") Integer expectedStatus);

    int requestCancelConditionally(@Param("id") Long id,
                                   @Param("expectedStatus") Integer expectedStatus,
                                   @Param("requestedBy") String requestedBy,
                                   @Param("reason") String reason);

    int respondCancelRequestConditionally(@Param("id") Long id,
                                          @Param("requestedBy") String requestedBy,
                                          @Param("approve") boolean approve);

    int withdrawCancelRequestConditionally(@Param("id") Long id,
                                           @Param("requestedBy") String requestedBy);

    int autoCancelStalePendingOrders(@Param("timeoutHours") int timeoutHours);
    int autoStartDueOrders();

    /**
     * 查询已到期、应由定时任务自动完成的译员订单（仅返回主键与译员用户 ID）
     * <p>定时自动完成需逐单条件更新并按成功笔数累加译员的 {@code total_orders}，
     * 因此先查出候选订单，再由服务层逐单执行条件完成。</p>
     *
     * @return 待自动完成的订单列表（status 为 1/2 且已过 end_time）
     */
    List<BizOrder> selectAutoCompletableOrders();

    /** 只允许已完成且尚未评价的译员订单被标记；并发时仅一次成功。 */
    int markCommentedConditionally(@Param("id") Long id);

    /**
     * 条件完成：仅当订单仍处于已接单(1)或进行中(2)时才允许完成
     * <p>与接单/取消同理，避免并发请求把已取消订单改成已完成。</p>
     *
     * @param id     订单 ID
     * @param status 目标状态（OrderStatus.COMPLETED）
     * @return 受影响行数，0 表示订单状态已被并发请求改变
     */
    int completeOrderConditionally(@Param("id") Long id,
                                   @Param("status") Integer status);

    /**
     * 标记线下转账已到账
     *
     * <p>项目未接入微信支付，双方在线下转账后由<b>译员</b>确认收款。
     * 条件更新，仅当订单处于已接单(1)/进行中(2)/已完成(3)且尚未标记到账时生效，
     * 因此重复点击或并发确认只会成功一次，不会把已到账金额覆盖成别的值。</p>
     *
     * @param id         订单 ID
     * @param paidAmount 实收金额（由调用方按订单金额判定后传入）
     * @return 受影响行数，0 表示订单状态不符或已确认过
     */
    int markPaidConditionally(@Param("id") Long id,
                              @Param("paidAmount") java.math.BigDecimal paidAmount);

    /**
     * 更新订单实体（通用更新方法）
     *
     * @param order 订单实体
     * @return 受影响行数
     */
    int updateById(BizOrder order);
}
