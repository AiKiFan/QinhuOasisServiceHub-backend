package com.qinhu.oasis.interpreter.service;

import com.qinhu.oasis.common.constant.OrderStatus;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.interpreter.dto.InterpreterOrderVO;
import com.qinhu.oasis.interpreter.entity.InterpreterProfile;
import com.qinhu.oasis.interpreter.mapper.InterpreterOrderMapper;
import com.qinhu.oasis.interpreter.mapper.InterpreterProfileMapper;
import com.qinhu.oasis.interpreter.service.impl.InterpreterServiceImpl;
import com.qinhu.oasis.sys.mapper.SysUserMapper;
import com.qinhu.oasis.tourism.entity.BizOrder;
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

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 译员联系方式可见性与线下收款确认测试
 *
 * <p>项目未接入微信支付（需企业资质 + 已备案 HTTPS 域名），改为线下转账。
 * 这带来两个必须守住的安全边界：</p>
 * <ol>
 *   <li><b>联系方式可见性</b>：译员电话只在订单进入「已接单」之后对订单双方下发。
 *       待接单时就下发，会让陌生人拿到号码并促成绕开平台的私下交易。</li>
 *   <li><b>收款确认权限</b>：只能由该订单的译员确认收款，下单人不能自称已付款。</li>
 * </ol>
 *
 * @author AiKiFan
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("译员联系方式可见性与线下收款确认")
class InterpreterContactVisibilityTest {

    private static final Long ORDER_ID = 5001L;
    private static final Long TOURIST_ID = 100L;
    private static final Long INTERPRETER_ID = 200L;
    private static final String PHONE = "13800138000";
    private static final String WECHAT = "wx_test_001";

    @Mock
    private InterpreterProfileMapper profileMapper;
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

    private BizOrder orderWithStatus(int status) {
        BizOrder order = new BizOrder();
        order.setId(ORDER_ID);
        order.setOrderType(1);
        order.setUserId(TOURIST_ID);
        order.setInterpreterId(INTERPRETER_ID);
        order.setStatus(status);
        order.setTotalAmount(new BigDecimal("300.00"));
        order.setPaidAmount(BigDecimal.ZERO);
        return order;
    }

    /** 订单列表查询返回的单条 VO（不含联系方式，联系方式由 service 按状态填充） */
    private InterpreterOrderVO baseVo() {
        InterpreterOrderVO vo = new InterpreterOrderVO();
        vo.setId(ORDER_ID);
        vo.setUserId(TOURIST_ID);
        vo.setInterpreterId(INTERPRETER_ID);
        return vo;
    }

    @Test
    @DisplayName("订单详情透传订单总额")
    void detailExposesTotalAmount() {
        InterpreterOrderVO source = baseVo();
        source.setTotalAmount(new BigDecimal("660.00"));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(orderWithStatus(OrderStatus.PENDING));
        when(orderMapper.selectVOById(ORDER_ID)).thenReturn(source);

        InterpreterOrderVO vo = interpreterService.getOrderDetail(ORDER_ID, INTERPRETER_ID);

        assertThat(vo.getTotalAmount()).isEqualByComparingTo("660.00");
    }

    @Test
    @DisplayName("订单详情按订单 ID 单条查询，不依赖最近 100 单列表窗口")
    void detailLoadsByOrderIdDirectly() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(orderWithStatus(OrderStatus.COMPLETED));
        InterpreterOrderVO source = baseVo();
        source.setStatus(OrderStatus.COMPLETED);
        source.setIsCommented(1);
        source.setReviewCreateTime(java.time.LocalDateTime.now().minusDays(2));
        when(orderMapper.selectVOById(ORDER_ID)).thenReturn(source);

        InterpreterOrderVO vo = interpreterService.getOrderDetail(ORDER_ID, TOURIST_ID);

        assertThat(vo.getId()).isEqualTo(ORDER_ID);
        assertThat(vo.getReviewEditable()).isTrue();
        verify(orderMapper, never()).selectByUserId(anyLong(), anyInt(), anyInt());
        verify(orderMapper, never()).selectByInterpreterId(anyLong(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("非订单当事人查看详情被拒绝")
    void strangerCannotViewDetail() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(orderWithStatus(OrderStatus.ACCEPTED));

        assertThatThrownBy(() -> interpreterService.getOrderDetail(ORDER_ID, 999L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.FORBIDDEN);

        verify(orderMapper, never()).selectVOById(anyLong());
    }

    private InterpreterProfile profileWithContact() {
        InterpreterProfile profile = new InterpreterProfile();
        profile.setId(15L);
        profile.setUserId(INTERPRETER_ID);
        profile.setContactPhone(PHONE);
        profile.setContactWechat(WECHAT);
        return profile;
    }

    @Nested
    @DisplayName("联系方式可见性门控")
    class ContactVisibility {

        @Test
        @DisplayName("待接单：不下发联系方式，且不去查译员档案")
        void pendingOrderHidesContact() {
            BizOrder order = orderWithStatus(OrderStatus.PENDING);
            when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
            when(orderMapper.selectVOById(ORDER_ID)).thenReturn(baseVo());

            InterpreterOrderVO vo = interpreterService.getOrderDetail(ORDER_ID, TOURIST_ID);

            assertThat(vo.getInterpreterContactPhone()).isNull();
            assertThat(vo.getInterpreterContactWechat()).isNull();
            verify(profileMapper, never()).selectByUserId(anyLong());
        }

        @Test
        @DisplayName("已接单：下发联系方式")
        void acceptedOrderRevealsContact() {
            BizOrder order = orderWithStatus(OrderStatus.ACCEPTED);
            when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
            when(orderMapper.selectVOById(ORDER_ID)).thenReturn(baseVo());
            when(profileMapper.selectByUserId(INTERPRETER_ID)).thenReturn(profileWithContact());

            InterpreterOrderVO vo = interpreterService.getOrderDetail(ORDER_ID, TOURIST_ID);

            assertThat(vo.getInterpreterContactPhone()).isEqualTo(PHONE);
            assertThat(vo.getInterpreterContactWechat()).isEqualTo(WECHAT);
        }

        @Test
        @DisplayName("进行中 / 已完成：同样下发联系方式")
        void inProgressAndCompletedRevealContact() {
            for (int status : new int[]{OrderStatus.IN_PROGRESS, OrderStatus.COMPLETED}) {
                when(orderMapper.selectById(ORDER_ID)).thenReturn(orderWithStatus(status));
                when(orderMapper.selectVOById(ORDER_ID)).thenReturn(baseVo());
                when(profileMapper.selectByUserId(INTERPRETER_ID)).thenReturn(profileWithContact());

                InterpreterOrderVO vo = interpreterService.getOrderDetail(ORDER_ID, TOURIST_ID);

                assertThat(vo.getInterpreterContactPhone())
                        .as("状态 %s 应下发联系方式", status).isEqualTo(PHONE);
            }
        }

        @Test
        @DisplayName("已取消：不下发联系方式")
        void cancelledOrderHidesContact() {
            BizOrder order = orderWithStatus(OrderStatus.CANCELLED);
            when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
            when(orderMapper.selectVOById(ORDER_ID)).thenReturn(baseVo());

            InterpreterOrderVO vo = interpreterService.getOrderDetail(ORDER_ID, TOURIST_ID);

            assertThat(vo.getInterpreterContactPhone()).isNull();
            verify(profileMapper, never()).selectByUserId(anyLong());
        }

        @Test
        @DisplayName("译员侧查看同一订单同样按状态下发")
        void interpreterSideAlsoGatedByStatus() {
            BizOrder order = orderWithStatus(OrderStatus.ACCEPTED);
            when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
            when(orderMapper.selectVOById(ORDER_ID)).thenReturn(baseVo());
            when(profileMapper.selectByUserId(INTERPRETER_ID)).thenReturn(profileWithContact());

            InterpreterOrderVO vo = interpreterService.getOrderDetail(ORDER_ID, INTERPRETER_ID);

            assertThat(vo.getInterpreterContactPhone()).isEqualTo(PHONE);
        }

        @Test
        @DisplayName("译员档案缺失时优雅跳过，不抛异常")
        void missingProfileDoesNotThrow() {
            BizOrder order = orderWithStatus(OrderStatus.ACCEPTED);
            when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
            when(orderMapper.selectVOById(ORDER_ID)).thenReturn(baseVo());
            when(profileMapper.selectByUserId(INTERPRETER_ID)).thenReturn(null);

            InterpreterOrderVO vo = interpreterService.getOrderDetail(ORDER_ID, TOURIST_ID);

            assertThat(vo.getInterpreterContactPhone()).isNull();
        }

        @Test
        @DisplayName("档案为历史占位号码时回退到用户真实手机号")
        void placeholderContactFallsBackToUserPhone() {
            InterpreterProfile placeholder = profileWithContact();
            placeholder.setContactPhone("00000000000");
            com.qinhu.oasis.sys.entity.SysUser user = new com.qinhu.oasis.sys.entity.SysUser();
            user.setId(INTERPRETER_ID);
            user.setPhone("13900000026");
            when(orderMapper.selectById(ORDER_ID)).thenReturn(orderWithStatus(OrderStatus.ACCEPTED));
            when(orderMapper.selectVOById(ORDER_ID)).thenReturn(baseVo());
            when(profileMapper.selectByUserId(INTERPRETER_ID)).thenReturn(placeholder);
            when(sysUserMapper.selectById(INTERPRETER_ID)).thenReturn(user);

            InterpreterOrderVO vo = interpreterService.getOrderDetail(ORDER_ID, TOURIST_ID);

            assertThat(vo.getInterpreterContactPhone()).isEqualTo("13900000026");
        }

        @Test
        @DisplayName("档案与用户均为占位号码时不下发假号码")
        void placeholderWithoutRealPhoneReturnsNull() {
            InterpreterProfile placeholder = profileWithContact();
            placeholder.setContactPhone("00000000000");
            com.qinhu.oasis.sys.entity.SysUser user = new com.qinhu.oasis.sys.entity.SysUser();
            user.setId(INTERPRETER_ID);
            user.setPhone("00000000000");
            when(orderMapper.selectById(ORDER_ID)).thenReturn(orderWithStatus(OrderStatus.ACCEPTED));
            when(orderMapper.selectVOById(ORDER_ID)).thenReturn(baseVo());
            when(profileMapper.selectByUserId(INTERPRETER_ID)).thenReturn(placeholder);
            when(sysUserMapper.selectById(INTERPRETER_ID)).thenReturn(user);

            InterpreterOrderVO vo = interpreterService.getOrderDetail(ORDER_ID, TOURIST_ID);

            assertThat(vo.getInterpreterContactPhone()).isNull();
        }

        @Test
        @DisplayName("已通过审核的译员可更新接单联系方式且不重置审核状态")
        void approvedInterpreterCanUpdateContactInfo() {
            InterpreterProfile approved = profileWithContact();
            approved.setStatus(com.qinhu.oasis.common.constant.InterpreterStatus.APPROVED);
            when(profileMapper.selectByUserId(INTERPRETER_ID)).thenReturn(approved);
            when(profileMapper.selectById(approved.getId())).thenReturn(approved);

            com.qinhu.oasis.interpreter.dto.ApplyInterpreterReq req =
                    new com.qinhu.oasis.interpreter.dto.ApplyInterpreterReq();
            req.setContactPhone("13712345678");
            req.setContactWechat("wx_new_001");

            var vo = interpreterService.updateMyApplication(req, INTERPRETER_ID);

            assertThat(approved.getContactPhone()).isEqualTo("13712345678");
            assertThat(approved.getContactWechat()).isEqualTo("wx_new_001");
            assertThat(approved.getStatus())
                    .isEqualTo(com.qinhu.oasis.common.constant.InterpreterStatus.APPROVED);
            assertThat(vo.getContactPhone()).isEqualTo("13712345678");
            verify(profileMapper).updateById(approved);
        }
    }

    @Nested
    @DisplayName("线下收款确认")
    class PaymentConfirmation {

        @Test
        @DisplayName("译员确认收款成功，按订单金额写入实付")
        void interpreterConfirmsSuccessfully() {
            when(orderMapper.selectById(ORDER_ID)).thenReturn(orderWithStatus(OrderStatus.ACCEPTED));
            when(orderMapper.markPaidConditionally(ORDER_ID, new BigDecimal("300.00"))).thenReturn(1);

            interpreterService.confirmPaymentReceived(ORDER_ID, INTERPRETER_ID);

            verify(orderMapper).markPaidConditionally(ORDER_ID, new BigDecimal("300.00"));
        }

        @Test
        @DisplayName("下单人不能确认收款（不能自证已付款）")
        void touristCannotConfirm() {
            when(orderMapper.selectById(ORDER_ID)).thenReturn(orderWithStatus(OrderStatus.ACCEPTED));

            assertThatThrownBy(() -> interpreterService.confirmPaymentReceived(ORDER_ID, TOURIST_ID))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.FORBIDDEN);

            verify(orderMapper, never()).markPaidConditionally(anyLong(), any());
        }

        @Test
        @DisplayName("待接单状态不允许确认收款")
        void pendingOrderRejectsConfirmation() {
            when(orderMapper.selectById(ORDER_ID)).thenReturn(orderWithStatus(OrderStatus.PENDING));

            assertThatThrownBy(() -> interpreterService.confirmPaymentReceived(ORDER_ID, INTERPRETER_ID))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.ORDER_STATUS_INVALID);
        }

        @Test
        @DisplayName("已取消订单不允许确认收款")
        void cancelledOrderRejectsConfirmation() {
            when(orderMapper.selectById(ORDER_ID)).thenReturn(orderWithStatus(OrderStatus.CANCELLED));

            assertThatThrownBy(() -> interpreterService.confirmPaymentReceived(ORDER_ID, INTERPRETER_ID))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.ORDER_STATUS_INVALID);
        }

        @Test
        @DisplayName("重复确认被拒（已到账金额大于 0）")
        void duplicateConfirmationRejected() {
            BizOrder order = orderWithStatus(OrderStatus.COMPLETED);
            order.setPaidAmount(new BigDecimal("300.00"));
            when(orderMapper.selectById(ORDER_ID)).thenReturn(order);

            assertThatThrownBy(() -> interpreterService.confirmPaymentReceived(ORDER_ID, INTERPRETER_ID))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.PAYMENT_ALREADY_CONFIRMED);

            verify(orderMapper, never()).markPaidConditionally(anyLong(), any());
        }

        @Test
        @DisplayName("并发兜底：条件更新影响行数为 0 时抛重复确认异常")
        void conditionalUpdateZeroRowsRejected() {
            when(orderMapper.selectById(ORDER_ID)).thenReturn(orderWithStatus(OrderStatus.ACCEPTED));
            when(orderMapper.markPaidConditionally(anyLong(), any())).thenReturn(0);

            assertThatThrownBy(() -> interpreterService.confirmPaymentReceived(ORDER_ID, INTERPRETER_ID))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.PAYMENT_ALREADY_CONFIRMED);
        }

        @Test
        @DisplayName("订单不存在时抛业务异常")
        void missingOrderRejected() {
            when(orderMapper.selectById(ORDER_ID)).thenReturn(null);

            assertThatThrownBy(() -> interpreterService.confirmPaymentReceived(ORDER_ID, INTERPRETER_ID))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.ORDER_NOT_EXIST);
        }
    }
}