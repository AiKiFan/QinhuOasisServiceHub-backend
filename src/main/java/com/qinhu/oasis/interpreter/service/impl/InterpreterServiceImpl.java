package com.qinhu.oasis.interpreter.service.impl;

import cn.hutool.core.lang.Snowflake;
import cn.hutool.core.util.IdUtil;
import com.qinhu.oasis.common.constant.InterpreterStatus;
import com.qinhu.oasis.common.constant.OrderStatus;
import com.qinhu.oasis.common.constant.OrderType;
import com.qinhu.oasis.common.constant.UserRole;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.i18n.LocaleContextHolder;
import com.qinhu.oasis.common.result.PageResult;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.util.PageUtils;
import com.qinhu.oasis.interpreter.dto.ApplyInterpreterReq;
import com.qinhu.oasis.interpreter.dto.BookInterpreterReq;
import com.qinhu.oasis.interpreter.dto.InterpreterOrderVO;
import com.qinhu.oasis.interpreter.dto.InterpreterVO;
import com.qinhu.oasis.interpreter.entity.InterpreterProfile;
import com.qinhu.oasis.interpreter.mapper.InterpreterOrderMapper;
import com.qinhu.oasis.interpreter.mapper.InterpreterProfileMapper;
import com.qinhu.oasis.interpreter.service.InterpreterService;
import com.qinhu.oasis.sys.mapper.SysUserMapper;
import com.qinhu.oasis.tourism.entity.BizOrder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * 译员业务服务实现
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InterpreterServiceImpl implements InterpreterService {

    @SuppressWarnings("deprecation")
    private static final Snowflake SNOWFLAKE = IdUtil.createSnowflake(1, 2);

    private final InterpreterProfileMapper profileMapper;
    private final InterpreterScoreService interpreterScoreService;
    private final InterpreterOrderMapper orderMapper;
    private final SysUserMapper sysUserMapper;
    private final I18nUtil i18nUtil;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public InterpreterVO applyInterpreter(ApplyInterpreterReq req, Long userId) {
        if (profileMapper.selectByUserId(userId) != null) {
            throw new BizException(ResultCode.INTERPRETER_PROFILE_EXISTS,
                    i18nUtil.msg(ResultCode.INTERPRETER_PROFILE_EXISTS));
        }
        InterpreterProfile profile = new InterpreterProfile();
        profile.setUserId(userId);
        profile.setRealName(req.getRealName());
        profile.setStudentId(req.getStudentId());
        profile.setSchool(req.getSchool());
        profile.setEnglishLevel(req.getEnglishLevel());
        profile.setCertUrl(req.getCertUrl());
        profile.setCertNo(req.getCertNo());
        profile.setIntroduction(req.getIntroduction());
        profile.setIntroductionEn(req.getIntroductionEn());
        profile.setServiceTypes(req.getServiceTypes());
        profile.setHourlyRate(req.getHourlyRate());
        // 联系方式用于订单确认后的线下转账，申请时为必填项
        profile.setContactPhone(req.getContactPhone());
        profile.setContactWechat(req.getContactWechat());
        profile.setStatus(InterpreterStatus.PENDING);
        profileMapper.insert(profile);
        log.info("Interpreter application submitted: profileId={}, userId={}", profile.getId(), userId);
        return toVO(profileMapper.selectById(profile.getId()));
    }

    @Override
    public PageResult<InterpreterVO> listInterpreters(String keyword, int page, int size) {
        int safeSize = PageUtils.normalizeSize(size);
        int offset = PageUtils.offset(page, safeSize);
        String kw = (keyword != null && !keyword.isBlank()) ? keyword.trim() : null;
        long total = profileMapper.countPage(kw);
        List<InterpreterVO> list = profileMapper.selectPage(kw, offset, safeSize);
        list.forEach(vo -> vo.setDisplayIntroduction(resolveIntroduction(vo)));
        return PageResult.of(total, list);
    }

    @Override
    public InterpreterVO getInterpreterDetail(Long profileId) {
        InterpreterProfile profile = profileMapper.selectById(profileId);
        if (profile == null || profile.getStatus() != InterpreterStatus.APPROVED) {
            throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
        }
        InterpreterVO vo = toVO(profile);
        // 关联 sys_user 获取头像和昵称
        var user = sysUserMapper.selectById(profile.getUserId());
        if (user != null) {
            vo.setAvatar(user.getAvatar());
            vo.setNickname(user.getNickname());
        }
        vo.setDisplayIntroduction(resolveIntroduction(vo));
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public InterpreterOrderVO bookInterpreter(BookInterpreterReq req, Long userId) {
        InterpreterProfile profile = profileMapper.selectById(req.getProfileId());
        if (profile == null) {
            throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
        }
        if (profile.getStatus() != InterpreterStatus.APPROVED) {
            throw new BizException(ResultCode.INTERPRETER_NOT_APPROVED,
                    i18nUtil.msg(ResultCode.INTERPRETER_NOT_APPROVED));
        }
        // 防止自预约：下单用户不能是译员本人
        if (userId.equals(profile.getUserId())) {
            throw new BizException(ResultCode.SELF_BOOKING_NOT_ALLOWED,
                    i18nUtil.msg(ResultCode.SELF_BOOKING_NOT_ALLOWED));
        }

        // 验证预约时间至少提前一天
        java.time.LocalDate tomorrow = java.time.LocalDate.now().plusDays(1);
        java.time.LocalDate startDay = req.getStartTime().toLocalDate();
        if (startDay.isBefore(tomorrow)) {
            throw new BizException(ResultCode.BOOKING_TIME_INVALID,
                    i18nUtil.msg(ResultCode.BOOKING_TIME_INVALID));
        }

        long hours = ChronoUnit.HOURS.between(req.getStartTime(), req.getEndTime());
        if (hours <= 0) {
            throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg(ResultCode.PARAM_ERROR));
        }
        BigDecimal totalAmount = profile.getHourlyRate().multiply(BigDecimal.valueOf(hours));

        BizOrder order = new BizOrder();
        order.setOrderNo(String.valueOf(SNOWFLAKE.nextId()));
        order.setOrderType(OrderType.INTERPRETER);
        order.setUserId(userId);
        order.setInterpreterId(profile.getUserId());
        order.setServiceType(req.getServiceType());
        order.setGroupSize(req.getGroupSize() != null ? req.getGroupSize() : 1);
        order.setStartTime(req.getStartTime());
        order.setEndTime(req.getEndTime());
        order.setTotalAmount(totalAmount);
        order.setPaidAmount(BigDecimal.ZERO);
        order.setStatus(OrderStatus.PENDING);
        order.setRemark(req.getRemark());
        order.setPhone(req.getPhone());
        orderMapper.insert(order);
        log.info("Interpreter order created: orderId={}, userId={}, interpreterId={}", order.getId(), userId, profile.getUserId());

        List<InterpreterOrderVO> result = orderMapper.selectByUserId(userId, 0, 1);
        return result.isEmpty() ? null : result.get(0);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void acceptOrder(Long orderId, Long userId) {
        BizOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException(ResultCode.ORDER_NOT_EXIST, i18nUtil.msg(ResultCode.ORDER_NOT_EXIST));
        }
        if (!userId.equals(order.getInterpreterId())) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
        }
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
        }
        LocalDateTime now = LocalDateTime.now();
        if (order.getStartTime() != null && order.getEndTime() != null
                && !order.getEndTime().isAfter(now)) {
            throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
        }
        int targetStatus = order.getStartTime() != null && !order.getStartTime().isAfter(now)
                ? OrderStatus.IN_PROGRESS : OrderStatus.WAITING_SERVICE;
        // SQL 再核对服务时间、订单类型与状态，避免接单与定时任务竞态。
        int affected = orderMapper.acceptOrderConditionally(
                orderId, userId, targetStatus, OrderStatus.PENDING);
        if (affected == 0) {
            throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
        }
        log.info("Interpreter order accepted: orderId={}, interpreterId={}", orderId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String cancelOrder(Long orderId, Long userId, String reason) {
        BizOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException(ResultCode.ORDER_NOT_EXIST, i18nUtil.msg(ResultCode.ORDER_NOT_EXIST));
        }
        boolean isUser = userId.equals(order.getUserId());
        boolean isInterpreter = userId.equals(order.getInterpreterId());
        if (!isUser && !isInterpreter) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
        }
        int status = order.getStatus();
        String requestedBy = isUser ? "user" : "interpreter";
        if (status != OrderStatus.PENDING && status != OrderStatus.WAITING_SERVICE
                && status != OrderStatus.IN_PROGRESS) {
            throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
        }
        // 先锁译员档案行，再改订单状态：与评价评分重算的加锁顺序保持一致（档案行 → 订单/评价行），避免死锁
        interpreterScoreService.lockByInterpreterUserId(order.getInterpreterId());
        // 直接取消与协商窗口统一由 SQL 的 NOW() 与 start_time 判定，服务层不再用应用时钟预判
        int affected;
        String action;
        if (status == OrderStatus.PENDING) {
            affected = orderMapper.cancelOrderConditionally(
                    orderId, OrderStatus.CANCELLED, requestedBy, reason, status);
            action = "cancelled";
        } else if (status == OrderStatus.WAITING_SERVICE) {
            affected = orderMapper.cancelOrderConditionally(
                    orderId, OrderStatus.CANCELLED, requestedBy, reason, status);
            if (affected > 0) {
                action = "cancelled";
            } else {
                affected = orderMapper.requestCancelConditionally(orderId, status, requestedBy, reason);
                action = "cancelRequested";
            }
        } else {
            affected = orderMapper.requestCancelConditionally(orderId, status, requestedBy, reason);
            action = "cancelRequested";
        }
        if (affected == 0) {
            throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
        }
        log.info("Interpreter order cancellation action: orderId={}, operatorId={}, previousStatus={}, action={}",
                orderId, userId, status, action);
        return action;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void respondCancelRequest(Long orderId, Long userId, boolean approve) {
        BizOrder order = pendingCancellation(orderId, userId);
        String requestedBy = order.getCancelRequestBy();
        boolean isApplicant = ("user".equals(requestedBy) && userId.equals(order.getUserId()))
                || ("interpreter".equals(requestedBy) && userId.equals(order.getInterpreterId()));
        if (isApplicant || (!"user".equals(requestedBy) && !"interpreter".equals(requestedBy))) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
        }
        // 先锁档案行再改订单状态，保持与评价重算一致的加锁顺序
        boolean affectsReviewScore = OrderStatus.COMPLETED == order.getPrevStatus();
        Long lockedProfileId = affectsReviewScore
                ? interpreterScoreService.lockByInterpreterUserId(order.getInterpreterId()) : null;
        if (orderMapper.respondCancelRequestConditionally(orderId, requestedBy, approve) == 0) {
            throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
        }
        if (affectsReviewScore) {
            // 同意取消后已完成订单变为已取消：扣减译员已完成订单数（拒绝则恢复已完成，不增减）
            if (approve && order.getInterpreterId() != null) {
                profileMapper.incrementTotalOrders(order.getInterpreterId(), -1);
            }
            interpreterScoreService.recalculateLocked(lockedProfileId);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void withdrawCancelRequest(Long orderId, Long userId) {
        BizOrder order = pendingCancellation(orderId, userId);
        String requestedBy = order.getCancelRequestBy();
        boolean isApplicant = ("user".equals(requestedBy) && userId.equals(order.getUserId()))
                || ("interpreter".equals(requestedBy) && userId.equals(order.getInterpreterId()));
        if (!isApplicant) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
        }
        // 先锁档案行再改订单状态，保持与评价重算一致的加锁顺序
        boolean affectsReviewScore = OrderStatus.COMPLETED == order.getPrevStatus();
        Long lockedProfileId = affectsReviewScore
                ? interpreterScoreService.lockByInterpreterUserId(order.getInterpreterId()) : null;
        if (orderMapper.withdrawCancelRequestConditionally(orderId, requestedBy) == 0) {
            throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
        }
        if (affectsReviewScore) {
            interpreterScoreService.recalculateLocked(lockedProfileId);
        }
    }

    private BizOrder pendingCancellation(Long orderId, Long userId) {
        BizOrder order = orderMapper.selectById(orderId);
        if (order == null || order.getOrderType() == null || order.getOrderType() != OrderType.INTERPRETER) {
            throw new BizException(ResultCode.ORDER_NOT_EXIST, i18nUtil.msg(ResultCode.ORDER_NOT_EXIST));
        }
        if (!userId.equals(order.getUserId()) && !userId.equals(order.getInterpreterId())) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
        }
        if (order.getStatus() != OrderStatus.CANCEL_PENDING) {
            throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
        }
        return order;
    }

    @Override
    public int autoCancelStalePendingOrders(int timeoutHours) {
        return orderMapper.autoCancelStalePendingOrders(timeoutHours);
    }

    @Override
    public int autoStartOrders() {
        return orderMapper.autoStartDueOrders();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int autoCompleteOrders() {
        // 逐单走条件完成：并发下只有真正完成成功的订单才给译员累加 total_orders，避免批量 UPDATE 后无法按译员计数
        List<BizOrder> candidates = orderMapper.selectAutoCompletableOrders();
        int completed = 0;
        for (BizOrder order : candidates) {
            if (orderMapper.completeOrderConditionally(order.getId(), OrderStatus.COMPLETED) == 1) {
                if (order.getInterpreterId() != null) {
                    profileMapper.incrementTotalOrders(order.getInterpreterId(), 1);
                }
                completed++;
            }
        }
        return completed;
    }

    @Override
    public PageResult<InterpreterOrderVO> listMyOrders(Long userId, int page, int size) {
        int safeSize = PageUtils.normalizeSize(size);
        int offset = PageUtils.offset(page, safeSize);
        long total = orderMapper.countByUserId(userId);
        List<InterpreterOrderVO> list = orderMapper.selectByUserId(userId, offset, safeSize);
        list.forEach(this::fillReviewEditable);
        return PageResult.of(total, list);
    }

    @Override
    public PageResult<InterpreterOrderVO> listReceivedOrders(Long interpreterId, Integer status, int page, int size) {
        // 仅已通过审核或暂停接单（仍可查看历史订单）的译员档案可访问接单列表
        InterpreterProfile profile = profileMapper.selectByUserId(interpreterId);
        Integer profileStatus = profile == null ? null : profile.getStatus();
        if (profileStatus == null
                || (profileStatus != InterpreterStatus.APPROVED && profileStatus != InterpreterStatus.PAUSED)) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
        }
        int safeSize = PageUtils.normalizeSize(size);
        int offset = PageUtils.offset(page, safeSize);
        List<InterpreterOrderVO> list = status == null
                ? orderMapper.selectByInterpreterId(interpreterId, offset, safeSize)
                : orderMapper.selectByInterpreterIdAndStatus(interpreterId, status, offset, safeSize);
        long total = status == null
                ? orderMapper.countByInterpreterId(interpreterId)
                : orderMapper.countByInterpreterIdAndStatus(interpreterId, status);
        list.forEach(this::fillReviewEditable);
        return PageResult.of(total, list);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void rejectOrder(Long orderId, Long userId, String reason) {
        BizOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException(ResultCode.ORDER_NOT_EXIST, i18nUtil.msg(ResultCode.ORDER_NOT_EXIST));
        }
        if (!userId.equals(order.getInterpreterId())) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
        }
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
        }
        int affected = orderMapper.cancelOrderConditionally(
                orderId, OrderStatus.CANCELLED, "interpreter", reason, OrderStatus.PENDING);
        if (affected == 0) {
            throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
        }
        log.info("Interpreter order rejected: orderId={}, interpreterId={}, reason={}", orderId, userId, reason);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void completeOrder(Long orderId, Long userId) {
        BizOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException(ResultCode.ORDER_NOT_EXIST, i18nUtil.msg(ResultCode.ORDER_NOT_EXIST));
        }
        if (order.getOrderType() == null || order.getOrderType() != OrderType.INTERPRETER
                || (!userId.equals(order.getUserId()) && !userId.equals(order.getInterpreterId()))) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
        }
        if (order.getStatus() != OrderStatus.ACCEPTED && order.getStatus() != OrderStatus.IN_PROGRESS) {
            throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
        }
        // 条件完成：约束 status 仍处于 1/2，避免把已取消/待协商订单改成已完成
        int affected = orderMapper.completeOrderConditionally(orderId, OrderStatus.COMPLETED);
        if (affected == 0) {
            throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
        }
        // 订单首次进入已完成：累加译员的已完成订单数（条件更新保证并发下只 +1）
        if (order.getInterpreterId() != null) {
            profileMapper.incrementTotalOrders(order.getInterpreterId(), 1);
        }
        log.info("Interpreter order completed: orderId={}, interpreterId={}", orderId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void confirmPaymentReceived(Long orderId, Long userId) {
        BizOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException(ResultCode.ORDER_NOT_EXIST, i18nUtil.msg(ResultCode.ORDER_NOT_EXIST));
        }
        // 只有该订单的译员能确认收款——下单人不能自己说自己付了
        if (!userId.equals(order.getInterpreterId())) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
        }
        // 只有已接单及之后的状态才允许确认收款；CANCELLED=4 比 ACCEPTED=1 大，
        // 不能用大小比较，否则已取消订单会被误判为可确认
        if (!isSettledStatus(order.getStatus())) {
            throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
        }
        if (order.getPaidAmount() != null
                && order.getPaidAmount().compareTo(java.math.BigDecimal.ZERO) > 0) {
            throw new BizException(ResultCode.PAYMENT_ALREADY_CONFIRMED,
                    i18nUtil.msg(ResultCode.PAYMENT_ALREADY_CONFIRMED));
        }
        // 条件更新兜底：并发重复点击时只有第一次生效，金额不会被覆盖
        int affected = orderMapper.markPaidConditionally(orderId, order.getTotalAmount());
        if (affected == 0) {
            throw new BizException(ResultCode.PAYMENT_ALREADY_CONFIRMED,
                    i18nUtil.msg(ResultCode.PAYMENT_ALREADY_CONFIRMED));
        }
        log.info("Interpreter payment confirmed: orderId={}, interpreterId={}, amount={}",
                orderId, userId, order.getTotalAmount());
    }

    @Override
    public PageResult<InterpreterVO> adminListProfiles(Integer status, int page, int size) {
        int safeSize = PageUtils.normalizeSize(size);
        int offset = PageUtils.offset(page, safeSize);
        long total = profileMapper.countAdminPage(status);
        List<InterpreterVO> list = profileMapper.selectAdminPage(status, offset, safeSize);
        return PageResult.of(total, list);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public InterpreterVO adminUpdateProfile(Long profileId, ApplyInterpreterReq req, Long adminId) {
        validateAdminUpdateReq(req);
        InterpreterProfile profile = profileMapper.selectById(profileId);
        if (profile == null) {
            throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
        }
        if (req.getRealName() != null && !req.getRealName().isBlank()) {
            profile.setRealName(req.getRealName());
        }
        if (req.getStudentId() != null && !req.getStudentId().isBlank()) {
            profile.setStudentId(req.getStudentId());
        }
        if (req.getSchool() != null) {
            profile.setSchool(req.getSchool());
        }
        if (req.getEnglishLevel() != null) {
            profile.setEnglishLevel(req.getEnglishLevel());
        }
        if (req.getCertUrl() != null) {
            profile.setCertUrl(req.getCertUrl());
        }
        if (req.getCertNo() != null) {
            profile.setCertNo(req.getCertNo());
        }
        if (req.getIntroduction() != null) {
            profile.setIntroduction(req.getIntroduction());
        }
        if (req.getIntroductionEn() != null) {
            profile.setIntroductionEn(req.getIntroductionEn());
        }
        if (req.getServiceTypes() != null) {
            profile.setServiceTypes(req.getServiceTypes());
        }
        if (req.getHourlyRate() != null) {
            profile.setHourlyRate(req.getHourlyRate());
        }
        if (req.getContactPhone() != null && !req.getContactPhone().isBlank()) {
            profile.setContactPhone(req.getContactPhone().trim());
        }
        if (req.getContactWechat() != null) {
            profile.setContactWechat(req.getContactWechat().trim());
        }
        profileMapper.updateById(profile);
        log.info("Admin updated interpreter profile: profileId={}, adminId={}", profileId, adminId);
        InterpreterVO vo = toVO(profile);
        fillOwnContactInfo(vo, profile);
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void adminReviewProfile(Long profileId, boolean approve, String rejectReason, Long adminId) {
        InterpreterProfile profile = profileMapper.selectById(profileId);
        if (profile == null) {
            throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
        }
        if (profile.getStatus() != InterpreterStatus.PENDING) {
            throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
        }
        int newStatus = approve ? InterpreterStatus.APPROVED : InterpreterStatus.REJECTED;
        profileMapper.updateStatus(profileId, newStatus, approve ? null : rejectReason);
        if (approve) {
            sysUserMapper.updateRole(profile.getUserId(), UserRole.STUDENT);
            log.info("Interpreter approved: profileId={}, userId={}, adminId={}", profileId, profile.getUserId(), adminId);
        } else {
            log.info("Interpreter rejected: profileId={}, userId={}, reason={}, adminId={}",
                    profileId, profile.getUserId(), rejectReason, adminId);
        }
    }

    // ───────────── 私有辅助方法 ─────────────

    /** 管理员编辑允许只提交部分字段，因此按实际传入字段逐个校验 */
    private void validateAdminUpdateReq(ApplyInterpreterReq req) {
        if (req == null) {
            throw paramError();
        }
        if (req.getRealName() != null && (req.getRealName().isBlank() || req.getRealName().length() > 50)) {
            throw paramError();
        }
        if (req.getStudentId() != null && (req.getStudentId().isBlank() || req.getStudentId().length() > 30)) {
            throw paramError();
        }
        if (req.getSchool() != null && req.getSchool().length() > 100) {
            throw paramError();
        }
        if (req.getEnglishLevel() != null && (req.getEnglishLevel() < 0 || req.getEnglishLevel() > 4)) {
            throw paramError();
        }
        if (req.getCertNo() != null && req.getCertNo().length() > 50) {
            throw paramError();
        }
        if (req.getIntroduction() != null && req.getIntroduction().length() > 1000) {
            throw paramError();
        }
        if (req.getIntroductionEn() != null && req.getIntroductionEn().length() > 1000) {
            throw paramError();
        }
        if (req.getServiceTypes() != null && (req.getServiceTypes() < 1 || req.getServiceTypes() > 3)) {
            throw paramError();
        }
        if (req.getHourlyRate() != null && req.getHourlyRate().compareTo(BigDecimal.ZERO) < 0) {
            throw paramError();
        }
        if (req.getContactPhone() != null
                && (req.getContactPhone().isBlank() || req.getContactPhone().length() > 20)) {
            throw paramError();
        }
        if (req.getContactWechat() != null && req.getContactWechat().length() > 50) {
            throw paramError();
        }
    }

    private BizException paramError() {
        return new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg(ResultCode.PARAM_ERROR));
    }

    private boolean isEnglish() {
        return Locale.ENGLISH.getLanguage().equals(LocaleContextHolder.get().getLanguage());
    }

    private String resolveIntroduction(InterpreterVO vo) {
        String en = vo.getIntroductionEn();
        return (isEnglish() && en != null && !en.isBlank()) ? en : vo.getIntroduction();
    }

    private InterpreterVO toVO(InterpreterProfile profile) {
        if (profile == null) return null;
        InterpreterVO vo = new InterpreterVO();
        vo.setId(profile.getId());
        vo.setUserId(profile.getUserId());
        vo.setRealName(profile.getRealName());
        vo.setStudentId(profile.getStudentId());
        vo.setSchool(profile.getSchool());
        vo.setEnglishLevel(profile.getEnglishLevel());
        vo.setCertUrl(profile.getCertUrl());
        vo.setCertNo(profile.getCertNo());
        vo.setIntroduction(profile.getIntroduction());
        vo.setIntroductionEn(profile.getIntroductionEn());
        vo.setServiceTypes(profile.getServiceTypes());
        vo.setHourlyRate(profile.getHourlyRate());
        vo.setRating(profile.getRating());
        vo.setReviewCount(profile.getReviewCount());
        vo.setTotalOrders(profile.getTotalOrders());
        vo.setStatus(profile.getStatus());
        vo.setRejectReason(profile.getRejectReason());
        vo.setCreateTime(profile.getCreateTime());
        return vo;
    }

    @Override
    public List<InterpreterVO> getInterpretersByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<InterpreterProfile> profiles = profileMapper.selectByIds(ids);
        return profiles.stream().map(profile -> {
            InterpreterVO vo = toVO(profile);
            var user = sysUserMapper.selectById(profile.getUserId());
            if (user != null) {
                vo.setAvatar(user.getAvatar());
                vo.setNickname(user.getNickname());
            }
            return vo;
        }).collect(Collectors.toList());
    }

    @Override
    public InterpreterVO getMyProfile(Long userId) {
        InterpreterProfile profile = profileMapper.selectByUserId(userId);
        InterpreterVO vo = toVO(profile);
        if (profile != null) {
            fillOwnContactInfo(vo, profile);
        }
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public InterpreterVO updateMyApplication(ApplyInterpreterReq req, Long userId) {
        InterpreterProfile profile = profileMapper.selectByUserId(userId);
        if (profile == null) {
            throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
        }
        if (profile.getStatus() == InterpreterStatus.APPROVED) {
            // 已入驻译员仅允许更新线下收款联系方式，不重置审核状态
            if (req.getContactPhone() == null || req.getContactPhone().isBlank()) {
                throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg(ResultCode.PARAM_ERROR));
            }
            profile.setContactPhone(req.getContactPhone().trim());
            profile.setContactWechat(req.getContactWechat() != null ? req.getContactWechat().trim() : null);
            profileMapper.updateById(profile);
            log.info("Interpreter contact updated: profileId={}, userId={}", profile.getId(), userId);
            InterpreterVO vo = toVO(profile);
            fillOwnContactInfo(vo, profile);
            return vo;
        }
        if (profile.getStatus() != InterpreterStatus.PENDING && profile.getStatus() != InterpreterStatus.REJECTED) {
            throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
        }
        // 被拒绝后重新提交：将状态重置为待审核
        if (profile.getStatus() == InterpreterStatus.REJECTED) {
            profile.setStatus(InterpreterStatus.PENDING);
        }
        profile.setRealName(req.getRealName());
        profile.setStudentId(req.getStudentId());
        profile.setSchool(req.getSchool());
        profile.setEnglishLevel(req.getEnglishLevel());
        profile.setCertUrl(req.getCertUrl());
        profile.setCertNo(req.getCertNo());
        profile.setIntroduction(req.getIntroduction());
        profile.setIntroductionEn(req.getIntroductionEn());
        profile.setServiceTypes(req.getServiceTypes());
        profile.setHourlyRate(req.getHourlyRate());
        profile.setContactPhone(req.getContactPhone().trim());
        profile.setContactWechat(req.getContactWechat() != null ? req.getContactWechat().trim() : null);
        profileMapper.updateById(profile);
        log.info("Interpreter application updated: profileId={}, userId={}", profile.getId(), userId);
        InterpreterVO vo = toVO(profileMapper.selectById(profile.getId()));
        if (vo != null) {
            fillOwnContactInfo(vo, profile);
        }
        return vo;
    }

    @Override
    public InterpreterOrderVO getOrderDetail(Long orderId, Long userId) {
        BizOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException(ResultCode.ORDER_NOT_EXIST, i18nUtil.msg(ResultCode.ORDER_NOT_EXIST));
        }
        // 验证权限：必须是订单的游客或译员
        boolean isUser = userId.equals(order.getUserId());
        boolean isInterpreter = userId.equals(order.getInterpreterId());
        if (!isUser && !isInterpreter) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
        }
        // 按订单 ID 单条查询完整 VO（含关联信息），不再从最近 100 单列表中过滤
        InterpreterOrderVO vo = orderMapper.selectVOById(orderId);
        if (vo == null) {
            throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
        }

        fillInterpreterContact(vo, order);
        fillReviewEditable(vo);
        return vo;
    }

    private void fillReviewEditable(InterpreterOrderVO vo) {
        vo.setReviewEditable(vo.getStatus() != null && vo.getStatus() == OrderStatus.COMPLETED
                && vo.getIsCommented() != null && vo.getIsCommented() == 1
                && vo.getReviewCreateTime() != null
                && !vo.getReviewCreateTime().isBefore(java.time.LocalDateTime.now().minusDays(7)));
    }

    /**
     * 按订单状态下发译员联系方式
     *
     * <p>项目未接入微信支付，双方在译员接单后走线下转账，因此需要交换联系方式。
     * 但联系方式属于敏感信息，必须卡住时机：</p>
     * <ul>
     *   <li>订单状态为待接单(0) → <b>不下发</b>。译员还没答应接单，
     *       此时给出电话只会促成绕开平台的私下交易与骚扰。</li>
     *   <li>订单状态为已取消(4)/退款相关(5,6) → <b>不下发</b>。
     *       订单已终结，再给联系方式只会带来后续骚扰。</li>
     *   <li>已接单(1)/进行中(2)/已完成(3) → 下发，仅限订单双方
     *       （调用方已通过订单归属校验）。</li>
     * </ul>
     *
     * <p><b>不能用 {@code status >= ACCEPTED} 判断</b>：状态值不是单调递增的语义，
     * CANCELLED=4 比 COMPLETED=3 大，用大小比较会把已取消订单误判为可见。</p>
     *
     * @param vo    订单 VO
     * @param order 订单实体，用于判断状态与查译员档案
     */
    private void fillInterpreterContact(InterpreterOrderVO vo, BizOrder order) {
        if (!isSettledStatus(order.getStatus())) {
            return;
        }
        InterpreterProfile profile = profileMapper.selectByUserId(order.getInterpreterId());
        String phone = profile != null ? resolveUsablePhone(profile.getContactPhone(), order.getInterpreterId()) : null;
        vo.setInterpreterContactPhone(phone);
        if (profile != null && profile.getContactWechat() != null && !profile.getContactWechat().isBlank()) {
            vo.setInterpreterContactWechat(profile.getContactWechat());
        }
    }

    private void fillOwnContactInfo(InterpreterVO vo, InterpreterProfile profile) {
        vo.setContactPhone(resolveUsablePhone(profile.getContactPhone(), profile.getUserId()));
        vo.setContactWechat(profile.getContactWechat());
    }

    /**
     * 历史迁移脚本曾将旧档案电话回填为 00000000000，此时回退到 sys_user 注册手机号
     */
    private String resolveUsablePhone(String profilePhone, Long interpreterUserId) {
        if (isUsablePhone(profilePhone)) {
            return profilePhone;
        }
        var user = sysUserMapper.selectById(interpreterUserId);
        if (user != null && isUsablePhone(user.getPhone())) {
            return user.getPhone();
        }
        return null;
    }

    private boolean isUsablePhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return false;
        }
        String trimmed = phone.trim();
        for (int i = 0; i < trimmed.length(); i++) {
            if (trimmed.charAt(i) != '0' && trimmed.charAt(i) != '+' && trimmed.charAt(i) != '-') {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断订单是否处于「已成交」状态：已接单、进行中、已完成
     *
     * <p>这两处都依赖它：联系方式下发与线下收款确认。二者共同的语义是
     * "译员已答应接单，交易成立"。</p>
     *
     * <p>显式白名单而非大小比较——状态值不是单调递进的，
     * {@code CANCELLED=4} 比 {@code COMPLETED=3} 大，用 {@code >=} 会把
     * 已取消订单误判为可交易。将来新增状态也不会被意外纳入。</p>
     */
    private boolean isSettledStatus(Integer status) {
        if (status == null) {
            return false;
        }
        return status == OrderStatus.ACCEPTED
                || status == OrderStatus.IN_PROGRESS
                || status == OrderStatus.COMPLETED;
    }
}
