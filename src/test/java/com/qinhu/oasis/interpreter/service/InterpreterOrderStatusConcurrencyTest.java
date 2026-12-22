package com.qinhu.oasis.interpreter.service;

import com.qinhu.oasis.common.constant.OrderStatus;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.interpreter.mapper.InterpreterOrderMapper;
import com.qinhu.oasis.interpreter.mapper.InterpreterProfileMapper;
import com.qinhu.oasis.interpreter.service.impl.InterpreterScoreService;
import com.qinhu.oasis.interpreter.service.impl.InterpreterServiceImpl;
import com.qinhu.oasis.sys.mapper.SysUserMapper;
import com.qinhu.oasis.tourism.entity.BizOrder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 译员订单状态流转竞态测试
 * <p>回归防护：{@code acceptOrder} / {@code cancelOrder} 原先只在前置查询里校验状态，
 * 随后用无状态条件的 {@code updateStatus} / {@code updateById} 写库，与停车模块属
 * 同一类"先查后改"竞态。两个并发请求都能通过前置校验，导致状态被覆盖
 * （典型场景：译员接单的同时游客取消，最终状态取决于谁后写）。</p>
 * <p>修复方式与停车一致——接单/取消都改为带状态前置条件的条件更新，并判断影响行数。</p>
 *
 * @author AiKiFan
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("译员订单接单/取消的状态并发防护")
class InterpreterOrderStatusConcurrencyTest {

    private static final Long ORDER_ID = 3001L;
    private static final Long INTERPRETER_USER_ID = 200L;
    private static final Long TOURIST_USER_ID = 100L;
    private static final String CANCEL_REASON = "行程变更";

    @Mock
    private InterpreterProfileMapper profileMapper;
    @Mock
    private InterpreterScoreService scoreService;
    @Mock
    private InterpreterOrderMapper orderMapper;
    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private I18nUtil i18nUtil;

    @InjectMocks
    private InterpreterServiceImpl interpreterService;

    @BeforeEach
    void setUp() {
        when(i18nUtil.msg(any(ResultCode.class))).thenReturn("error");
    }

    private BizOrder pendingOrder() {
        BizOrder order = new BizOrder();
        order.setId(ORDER_ID);
        order.setOrderType(1);
        order.setUserId(TOURIST_USER_ID);
        order.setInterpreterId(INTERPRETER_USER_ID);
        order.setStatus(OrderStatus.PENDING);
        return order;
    }

    @Test
    @DisplayName("并发接单兜底：条件更新影响行数为 0 时抛异常（防重复接单/状态覆盖）")
    void shouldRejectWhenConditionalAcceptAffectsNoRow() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(pendingOrder());
        // 模拟：前置查到的还是 PENDING，但执行更新时已被并发请求改写 → 影响行数 0
        when(orderMapper.acceptOrderConditionally(anyLong(), anyLong(), anyInt(), anyInt())).thenReturn(0);

        assertThatThrownBy(() -> interpreterService.acceptOrder(ORDER_ID, INTERPRETER_USER_ID))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.ORDER_STATUS_INVALID);
    }

    @Test
    @DisplayName("正常接单：条件更新影响行数为 1 时成功，且带 PENDING 前置条件")
    void shouldAcceptWhenConditionalUpdateSucceeds() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(pendingOrder());
        when(orderMapper.acceptOrderConditionally(anyLong(), anyLong(), anyInt(), anyInt())).thenReturn(1);

        interpreterService.acceptOrder(ORDER_ID, INTERPRETER_USER_ID);

        verify(orderMapper).acceptOrderConditionally(
                ORDER_ID, INTERPRETER_USER_ID, OrderStatus.ACCEPTED, OrderStatus.PENDING);
    }

    @Test
    @DisplayName("非本人订单拒绝接单，且不触发任何更新")
    void shouldRejectAcceptByOtherUser() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(pendingOrder());

        assertThatThrownBy(() -> interpreterService.acceptOrder(ORDER_ID, 999L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.FORBIDDEN);

        verify(orderMapper, never()).acceptOrderConditionally(anyLong(), anyLong(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("订单不存在时接单抛出 3001")
    void shouldRejectAcceptWhenOrderMissing() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(null);

        assertThatThrownBy(() -> interpreterService.acceptOrder(ORDER_ID, INTERPRETER_USER_ID))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.ORDER_NOT_EXIST);
    }

    @Test
    @DisplayName("并发取消兜底：条件更新影响行数为 0 时抛异常（防已接单订单被取消）")
    void shouldRejectWhenConditionalCancelAffectsNoRow() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(pendingOrder());
        when(orderMapper.cancelOrderConditionally(anyLong(), anyInt(), anyString(), anyString(), anyInt())).thenReturn(0);

        assertThatThrownBy(() -> interpreterService.cancelOrder(ORDER_ID, TOURIST_USER_ID, CANCEL_REASON))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.ORDER_STATUS_INVALID);
    }

    @Test
    @DisplayName("正常取消：条件更新影响行数为 1 时成功")
    void shouldCancelWhenConditionalUpdateSucceeds() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(pendingOrder());
        when(orderMapper.cancelOrderConditionally(anyLong(), anyInt(), anyString(), anyString(), anyInt())).thenReturn(1);

        interpreterService.cancelOrder(ORDER_ID, TOURIST_USER_ID, CANCEL_REASON);

        verify(orderMapper).cancelOrderConditionally(
                ORDER_ID, OrderStatus.CANCELLED, "user", CANCEL_REASON, OrderStatus.PENDING);
    }

    @Test
    @DisplayName("无关用户取消订单被拒绝，且不触发任何更新")
    void shouldRejectCancelByUnrelatedUser() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(pendingOrder());

        assertThatThrownBy(() -> interpreterService.cancelOrder(ORDER_ID, 999L, CANCEL_REASON))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.FORBIDDEN);

        verify(orderMapper, never()).cancelOrderConditionally(anyLong(), anyInt(), anyString(), anyString(), anyInt());
    }
}
