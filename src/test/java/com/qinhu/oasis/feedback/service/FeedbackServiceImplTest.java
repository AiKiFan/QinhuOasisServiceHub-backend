package com.qinhu.oasis.feedback.service;

import com.qinhu.oasis.common.constant.FeedbackStatus;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.feedback.dto.AppendReplyReq;
import com.qinhu.oasis.feedback.dto.FeedbackVO;
import com.qinhu.oasis.feedback.dto.ReplyFeedbackReq;
import com.qinhu.oasis.feedback.dto.UpdateFeedbackReq;
import com.qinhu.oasis.feedback.entity.SysFeedback;
import com.qinhu.oasis.feedback.mapper.SysFeedbackMapper;
import com.qinhu.oasis.feedback.service.impl.FeedbackServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("FeedbackService 图片清空、状态码与并发回复")
class FeedbackServiceImplTest {

    private static final Long USER_ID = 10L;
    private static final Long FEEDBACK_ID = 5L;

    @Mock
    private SysFeedbackMapper feedbackMapper;
    @Mock
    private I18nUtil i18nUtil;

    private FeedbackServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new FeedbackServiceImpl(feedbackMapper, i18nUtil);
        when(i18nUtil.msg(any(ResultCode.class))).thenReturn("error");
    }

    private FeedbackVO owned(Integer status, String images) {
        FeedbackVO vo = new FeedbackVO();
        vo.setId(FEEDBACK_ID);
        vo.setUserId(USER_ID);
        vo.setStatus(status);
        vo.setImages(images);
        return vo;
    }

    private UpdateFeedbackReq updateReq(List<String> images) {
        UpdateFeedbackReq req = new UpdateFeedbackReq();
        req.setTitle("标题");
        req.setContent("内容");
        req.setImages(images);
        return req;
    }

    @Test
    @DisplayName("显式传空图片列表表示清空图片")
    void updateWithEmptyImagesShouldClear() {
        when(feedbackMapper.selectById(FEEDBACK_ID)).thenReturn(owned(FeedbackStatus.PENDING, "[\"old\"]"));
        when(feedbackMapper.updateUserFields(anyLong(), any(), any(), any(), any())).thenReturn(1);

        service.updateFeedback(FEEDBACK_ID, updateReq(List.of()), USER_ID);

        verify(feedbackMapper).updateUserFields(eq(FEEDBACK_ID), eq("标题"), eq("内容"), isNull(), any());
    }

    @Test
    @DisplayName("images 为 null 时保留原有图片")
    void updateWithNullImagesShouldKeepOld() {
        when(feedbackMapper.selectById(FEEDBACK_ID)).thenReturn(owned(FeedbackStatus.PENDING, "[\"old\"]"));
        when(feedbackMapper.updateUserFields(anyLong(), any(), any(), any(), any())).thenReturn(1);

        service.updateFeedback(FEEDBACK_ID, updateReq(null), USER_ID);

        verify(feedbackMapper).updateUserFields(eq(FEEDBACK_ID), eq("标题"), eq("内容"), eq("[\"old\"]"), any());
    }

    @Test
    @DisplayName("反馈状态不允许修改时返回反馈状态错误码而非订单状态码")
    void updateWithWrongStatusShouldUseFeedbackCode() {
        when(feedbackMapper.selectById(FEEDBACK_ID)).thenReturn(owned(FeedbackStatus.PROCESSING, null));

        assertThatThrownBy(() -> service.updateFeedback(FEEDBACK_ID, updateReq(null), USER_ID))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.FEEDBACK_STATUS_INVALID);

        verify(feedbackMapper, never()).updateUserFields(anyLong(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("管理员回复已解决反馈时返回反馈状态错误码且不更新")
    void adminReplyShouldRejectResolvedWithFeedbackCode() {
        SysFeedback locked = new SysFeedback();
        locked.setId(FEEDBACK_ID);
        locked.setStatus(FeedbackStatus.RESOLVED);
        when(feedbackMapper.selectByIdForUpdate(FEEDBACK_ID)).thenReturn(locked);
        ReplyFeedbackReq req = new ReplyFeedbackReq();
        req.setReplyContent("回复");
        req.setStatus(FeedbackStatus.PROCESSING);

        assertThatThrownBy(() -> service.adminReply(FEEDBACK_ID, req, 1L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.FEEDBACK_STATUS_INVALID);

        verify(feedbackMapper, never()).updateReply(anyLong(), any(), anyInt(), anyLong(), any());
    }

    @Test
    @DisplayName("用户追加回复在行锁内读取最新回复内容后拼接")
    void appendReplyShouldUseLockedLatestContent() {
        when(feedbackMapper.selectById(FEEDBACK_ID)).thenReturn(owned(FeedbackStatus.PROCESSING, null));
        SysFeedback locked = new SysFeedback();
        locked.setId(FEEDBACK_ID);
        locked.setStatus(FeedbackStatus.PROCESSING);
        locked.setReplyContent("[old] 管理员回复");
        when(feedbackMapper.selectByIdForUpdate(FEEDBACK_ID)).thenReturn(locked);
        AppendReplyReq req = new AppendReplyReq();
        req.setReplyContent("用户补充");

        service.appendUserReply(FEEDBACK_ID, req, USER_ID);

        ArgumentCaptor<String> contentCaptor = ArgumentCaptor.forClass(String.class);
        verify(feedbackMapper).appendReplyContent(eq(FEEDBACK_ID), contentCaptor.capture(), eq(FeedbackStatus.PROCESSING));
        assertThat(contentCaptor.getValue())
                .startsWith("[old] 管理员回复\n---\n")
                .contains("用户补充");
    }
}