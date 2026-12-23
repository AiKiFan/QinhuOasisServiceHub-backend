package com.qinhu.oasis.feedback.service.impl;

import cn.hutool.json.JSONUtil;
import com.qinhu.oasis.common.constant.FeedbackStatus;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.i18n.LocaleContextHolder;
import com.qinhu.oasis.common.result.PageResult;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.util.PageUtils;
import com.qinhu.oasis.feedback.dto.CreateFeedbackReq;
import com.qinhu.oasis.feedback.dto.FeedbackVO;
import com.qinhu.oasis.feedback.dto.ReplyFeedbackReq;
import com.qinhu.oasis.feedback.dto.UpdateFeedbackReq;
import com.qinhu.oasis.feedback.dto.AppendReplyReq;
import com.qinhu.oasis.feedback.entity.SysFeedback;
import com.qinhu.oasis.feedback.mapper.SysFeedbackMapper;
import com.qinhu.oasis.feedback.service.FeedbackService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/**
 * 投诉建议业务服务实现
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeedbackServiceImpl implements FeedbackService {

    private final SysFeedbackMapper feedbackMapper;
    private final I18nUtil i18nUtil;

    /**
     * 根据当前语言环境获取管理员身份标签
     */
    private String getAdminRoleLabel() {
        Locale locale = LocaleContextHolder.get();
        boolean isEnglish = locale.getLanguage().equals("en");
        return isEnglish ? "[Admin]" : "[管理员]";
    }

    /**
     * 根据当前语言环境获取用户身份标签
     */
    private String getUserRoleLabel() {
        Locale locale = LocaleContextHolder.get();
        boolean isEnglish = locale.getLanguage().equals("en");
        return isEnglish ? "[User]" : "[用户]";
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FeedbackVO createFeedback(CreateFeedbackReq req, Long userId) {
        SysFeedback feedback = new SysFeedback();
        feedback.setUserId(userId);
        feedback.setFeedbackType(req.getFeedbackType());
        feedback.setTitle(req.getTitle());
        feedback.setContent(req.getContent());
        feedback.setImages(req.getImages() != null && !req.getImages().isEmpty()
                ? JSONUtil.toJsonStr(req.getImages()) : null);
        feedback.setContact(req.getContact());
        feedback.setStatus(FeedbackStatus.PENDING);
        feedbackMapper.insert(feedback);
        log.info("Feedback submitted: id={}, type={}, userId={}", feedback.getId(), req.getFeedbackType(), userId);
        return feedbackMapper.selectById(feedback.getId());
    }

    @Override
    public PageResult<FeedbackVO> adminListFeedback(Integer status, Integer feedbackType, int page, int size) {
        int safeSize = PageUtils.normalizeSize(size);
        int offset = PageUtils.offset(page, safeSize);
        long total = feedbackMapper.countAdminPage(status, feedbackType);
        List<FeedbackVO> list = feedbackMapper.selectAdminPage(status, feedbackType, offset, safeSize);
        return PageResult.of(total, list);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void adminReply(Long feedbackId, ReplyFeedbackReq req, Long adminId) {
        SysFeedback existing = feedbackMapper.selectByIdForUpdate(feedbackId);
        if (existing == null) {
            throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
        }
        Integer status = existing.getStatus();
        if (status != null && (status == FeedbackStatus.RESOLVED || status == FeedbackStatus.CLOSED)) {
            throw new BizException(ResultCode.FEEDBACK_STATUS_INVALID,
                    i18nUtil.msg(ResultCode.FEEDBACK_STATUS_INVALID));
        }

        // 追加管理员回复（根据语言环境拼接身份标签）
        String prev = existing.getReplyContent() == null ? "" : existing.getReplyContent();
        String separator = prev.isEmpty() ? "" : "\n---\n";
        String timestamp = LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        // 根据语言环境获取 [管理员] 或 [Admin]
        String roleLabel = getAdminRoleLabel();
        String fullReply = prev + separator + "[" + timestamp + "] " + roleLabel + " " + req.getReplyContent();

        feedbackMapper.updateReply(feedbackId, fullReply, req.getStatus(), adminId, LocalDateTime.now());
        log.info("Feedback replied: id={}, newStatus={}, adminId={}", feedbackId, req.getStatus(), adminId);
    }

    @Override
    public PageResult<FeedbackVO> getMyFeedbackList(Long userId, int page, int size) {
        int safeSize = PageUtils.normalizeSize(size);
        int offset = PageUtils.offset(page, safeSize);
        long total = feedbackMapper.countByUserId(userId);
        List<FeedbackVO> list = feedbackMapper.selectByUserIdPage(userId, offset, safeSize);
        return PageResult.of(total, list);
    }

    @Override
    public FeedbackVO getMyFeedbackDetail(Long feedbackId, Long userId) {
        return requireOwned(feedbackId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FeedbackVO updateFeedback(Long feedbackId, UpdateFeedbackReq req, Long userId) {
        FeedbackVO existing = requireOwned(feedbackId, userId);
        if (existing.getStatus() == null || existing.getStatus() != FeedbackStatus.PENDING) {
            throw new BizException(ResultCode.FEEDBACK_STATUS_INVALID,
                    i18nUtil.msg(ResultCode.FEEDBACK_STATUS_INVALID));
        }
        // 前端未提供 images（null）时保留旧图；显式传空列表表示清空图片
        String images = existing.getImages();
        if (req.getImages() != null) {
            images = req.getImages().isEmpty() ? null : JSONUtil.toJsonStr(req.getImages());
        }
        feedbackMapper.updateUserFields(feedbackId, req.getTitle(), req.getContent(), images, req.getContact());
        log.info("Feedback updated by user: id={}, userId={}", feedbackId, userId);
        return feedbackMapper.selectById(feedbackId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void appendUserReply(Long feedbackId, AppendReplyReq req, Long userId) {
        requireOwned(feedbackId, userId);
        SysFeedback locked = feedbackMapper.selectByIdForUpdate(feedbackId);
        if (locked == null) {
            throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
        }
        if (locked.getStatus() == null || locked.getStatus() != FeedbackStatus.PROCESSING) {
            throw new BizException(ResultCode.FEEDBACK_STATUS_INVALID,
                    i18nUtil.msg(ResultCode.FEEDBACK_STATUS_INVALID));
        }
        // 在行锁内读取最新回复内容并追加用户回复（根据语言环境拼接身份标签）
        String prev = locked.getReplyContent() == null ? "" : locked.getReplyContent();
        String separator = prev.isEmpty() ? "" : "\n---\n";
        String timestamp = LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        // 根据语言环境获取 [用户] 或 [User]
        String roleLabel = getUserRoleLabel();
        String appended = prev + separator + "[" + timestamp + "] " + roleLabel + " " + req.getReplyContent();
        feedbackMapper.appendReplyContent(feedbackId, appended, FeedbackStatus.PROCESSING);
        log.info("Feedback user-reply appended: id={}, userId={}", feedbackId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void closeFeedback(Long feedbackId, Long userId) {
        FeedbackVO existing = requireOwned(feedbackId, userId);
        Integer status = existing.getStatus();
        if (status == null || (status != FeedbackStatus.PENDING && status != FeedbackStatus.PROCESSING)) {
            throw new BizException(ResultCode.FEEDBACK_STATUS_INVALID,
                    i18nUtil.msg(ResultCode.FEEDBACK_STATUS_INVALID));
        }
        feedbackMapper.updateStatus(feedbackId, FeedbackStatus.CLOSED);
        log.info("Feedback closed by user: id={}, userId={}", feedbackId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void resolveFeedback(Long feedbackId, Long userId) {
        FeedbackVO existing = requireOwned(feedbackId, userId);
        if (existing.getStatus() == null || existing.getStatus() != FeedbackStatus.PROCESSING) {
            throw new BizException(ResultCode.FEEDBACK_STATUS_INVALID,
                    i18nUtil.msg(ResultCode.FEEDBACK_STATUS_INVALID));
        }
        feedbackMapper.updateStatus(feedbackId, FeedbackStatus.RESOLVED);
        log.info("Feedback resolved by user: id={}, userId={}", feedbackId, userId);
    }

    private FeedbackVO requireOwned(Long feedbackId, Long userId) {
        FeedbackVO existing = feedbackMapper.selectById(feedbackId);
        if (existing == null) {
            throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
        }
        if (existing.getUserId() == null || !existing.getUserId().equals(userId)) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
        }
        return existing;
    }
}
