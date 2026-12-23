package com.qinhu.oasis.tourism.mapper;

import com.qinhu.oasis.tourism.entity.BizOrder;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 业务订单数据访问层（MyBatis Mapper），对应 mapper/tourism/BizOrderMapper.xml
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
public interface BizOrderMapper {

    /**
     * 插入订单记录，自动回填主键 ID
     *
     * @param order 订单实体
     * @return 受影响行数
     */
    int insert(BizOrder order);

    /**
     * 根据 ID 查询订单（排除软删除记录）
     *
     * @param id 订单 ID
     * @return 订单实体，不存在时返回 null
     */
    BizOrder selectById(@Param("id") Long id);

    /**
     * 更新订单状态
     *
     * @param id     订单 ID
     * @param status 目标状态（参见 OrderStatus）
     * @return 受影响行数
     */
    int updateStatus(@Param("id") Long id, @Param("status") Integer status);

    /**
     * 更新订单实付金额（停车结算时使用）
     *
     * @param id          订单ID
     * @param paidAmount 实付金额
     * @return 受影响行数
     */
    int updatePaidAmount(@Param("id") Long id, @Param("paidAmount") java.math.BigDecimal paidAmount);

    /**
     * 停车订单条件结算：写回结束时间、应付金额、实付金额与完成状态
     * <p>仅更新仍处于未完成状态的停车订单，避免并发或重复结算覆盖已完成/已取消订单。</p>
     *
     * @param id          订单 ID
     * @param endTime     实际结束时间
     * @param totalAmount 应付金额
     * @param paidAmount  实付金额
     * @return 受影响行数，0 表示订单不存在、类型不符或状态已变化
     */
    int settleParkingOrder(@Param("id") Long id,
                           @Param("endTime") LocalDateTime endTime,
                           @Param("totalAmount") BigDecimal totalAmount,
                           @Param("paidAmount") BigDecimal paidAmount);
}
