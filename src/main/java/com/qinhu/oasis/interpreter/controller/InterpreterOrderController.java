package com.qinhu.oasis.interpreter.controller;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.idempotent.Idempotent;
import com.qinhu.oasis.common.result.PageResult;
import com.qinhu.oasis.common.result.Result;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.security.LoginUser;
import com.qinhu.oasis.interpreter.dto.BookInterpreterReq;
import com.qinhu.oasis.interpreter.dto.CancelOrderReq;
import com.qinhu.oasis.interpreter.dto.InterpreterOrderVO;
import com.qinhu.oasis.interpreter.dto.RespondCancelRequestReq;
import com.qinhu.oasis.interpreter.service.InterpreterService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 翻译服务订单 REST 接口控制器（均需登录）
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
@RestController
@RequestMapping("/interpreter-orders")
@RequiredArgsConstructor
public class InterpreterOrderController {

    private final InterpreterService interpreterService;
    private final I18nUtil i18nUtil;

    /** 模拟支付开关，默认关闭；仅本地演示流程时开启 */
    @Value("${app.payment.mock-enabled:false}")
    private boolean mockPaymentEnabled;

    /**
     * 预约译员服务，创建翻译订单（需登录）
     *
     * <p>标注 {@link Idempotent}：客户端连点、网络重试都会带上同一个
     * {@code Idempotency-Key}，重复请求在拦截器层即被拒绝，不会产生多条订单。</p>
     *
     * @param req 预约参数
     * @return 新建订单 VO
     */
    @Idempotent
    @PostMapping
    public Result<InterpreterOrderVO> bookInterpreter(@Valid @RequestBody BookInterpreterReq req) {
        Long userId = requireLogin();
        return Result.ok(interpreterService.bookInterpreter(req, userId));
    }

    /**
     * 译员接单（需登录，且必须是该订单指定的译员）
     *
     * @param id 订单 ID
     * @return 操作结果
     */
    @PostMapping("/{id}/accept")
    public Result<Void> acceptOrder(@PathVariable Long id) {
        Long userId = requireLogin();
        interpreterService.acceptOrder(id, userId);
        return Result.ok(null);
    }

    /**
     * 取消翻译订单（需登录，游客或译员均可操作）
     *
     * @param id  订单 ID
     * @param req 取消理由（可选）
     * @return 操作结果
     */
    @PostMapping("/{id}/cancel")
    public Result<Map<String, String>> cancelOrder(@PathVariable Long id, @Valid @RequestBody(required = false) CancelOrderReq req) {
        Long userId = requireLogin();
        String reason = req != null ? req.getReason() : null;
        String action = interpreterService.cancelOrder(id, userId, reason);
        return Result.ok(Map.of("action", action));
    }

    /**
     * 分页查询当前用户的翻译订单列表（需登录）
     *
     * @param page 页码，默认1
     * @param size 每页条数，默认10
     * @return 分页结果
     */
    @PostMapping("/{id}/cancel-request/respond")
    public Result<Void> respondCancelRequest(@PathVariable Long id,
                                             @Valid @RequestBody RespondCancelRequestReq req) {
        interpreterService.respondCancelRequest(id, requireLogin(), req.getApprove());
        return Result.ok(null);
    }

    @PostMapping("/{id}/cancel-request/withdraw")
    public Result<Void> withdrawCancelRequest(@PathVariable Long id) {
        interpreterService.withdrawCancelRequest(id, requireLogin());
        return Result.ok(null);
    }

    @GetMapping("/mine")
    public Result<PageResult<InterpreterOrderVO>> listMyOrders(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        Long userId = requireLogin();
        return Result.ok(interpreterService.listMyOrders(userId, page, size));
    }

    /**
     * 译员查看收到的订单列表（需登录，且当前用户存在已通过或暂停接单的译员档案；按本人译员用户 ID 查询）
     *
     * @param status 状态筛选（不传则查全部）
     * @param page   页码，默认1
     * @param size   每页条数，默认10
     * @return 分页结果
     */
    @GetMapping("/received")
    public Result<PageResult<InterpreterOrderVO>> listReceivedOrders(
            @RequestParam(required = false) Integer status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        Long userId = requireLogin();
        return Result.ok(interpreterService.listReceivedOrders(userId, status, page, size));
    }

    /**
     * 译员拒绝订单（需登录，且必须是该订单指定的译员）
     *
     * @param id  订单 ID
     * @param req 拒绝理由（可选）
     * @return 操作结果
     */
    @PostMapping("/{id}/reject")
    public Result<Void> rejectOrder(@PathVariable Long id, @Valid @RequestBody(required = false) CancelOrderReq req) {
        Long userId = requireLogin();
        String reason = req != null ? req.getReason() : null;
        interpreterService.rejectOrder(id, userId, reason);
        return Result.ok(null);
    }

    /**
     * 游客确认完成或译员完成服务（需登录，且必须是订单双方之一）
     *
     * @param id 订单 ID
     * @return 操作结果
     */
    @PostMapping("/{id}/complete")
    public Result<Void> completeOrder(@PathVariable Long id) {
        Long userId = requireLogin();
        interpreterService.completeOrder(id, userId);
        return Result.ok(null);
    }

    /**
     * 译员确认已收到线下转账（需登录，且必须是该订单的译员）
     *
     * <p>项目未接入微信支付，双方线下转账后由译员确认收款，将实付金额记为订单金额。
     * 下单人不能调用此接口——"自己说自己付了"没有意义。</p>
     *
     * @param id 订单 ID
     * @return 操作结果
     */
    @PostMapping("/{id}/confirm-payment")
    public Result<Void> confirmPayment(@PathVariable Long id) {
        Long userId = requireLogin();
        interpreterService.confirmPaymentReceived(id, userId);
        return Result.ok(null);
    }

    /**
     * 模拟支付（仅演示用，由 {@code app.payment.mock-enabled} 开关控制）
     *
     * <p>真实微信支付需要企业资质与已备案的 HTTPS 域名，本项目未接入。
     * 此接口只为让订单状态机在演示时能跑完整流程，<b>不涉及任何真实资金</b>。</p>
     *
     * <p>开关默认关闭；生产环境保持关闭时该接口直接返回业务错误，不会生效。</p>
     *
     * @param id 订单 ID
     * @return 操作结果
     */
    @PostMapping("/{id}/mock-pay")
    public Result<Void> mockPay(@PathVariable Long id) {
        Long userId = requireLogin();
        if (!mockPaymentEnabled) {
            throw new BizException(ResultCode.FORBIDDEN, "模拟支付未开启");
        }
        interpreterService.confirmPaymentReceived(id, userId);
        return Result.ok(null);
    }

    /**
     * 获取订单详情（需登录，订单所有者或译员可查看）
     *
     * @param id 订单 ID
     * @return 订单 VO
     */
    @GetMapping("/{id}")
    public Result<InterpreterOrderVO> getOrderDetail(@PathVariable Long id) {
        Long userId = requireLogin();
        return Result.ok(interpreterService.getOrderDetail(id, userId));
    }

    // ───────────── 私有辅助方法 ─────────────

    private Long requireLogin() {
        Long userId = LoginUser.getUserId();
        if (userId == null) {
            throw new BizException(ResultCode.UNAUTHORIZED, i18nUtil.msg(ResultCode.UNAUTHORIZED));
        }
        return userId;
    }
}
