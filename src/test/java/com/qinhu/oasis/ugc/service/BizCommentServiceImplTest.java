package com.qinhu.oasis.ugc.service;

import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.ugc.entity.BizComment;
import com.qinhu.oasis.ugc.mapper.BizCommentMapper;
import com.qinhu.oasis.ugc.mapper.UgcPostMapper;
import com.qinhu.oasis.ugc.service.impl.BizCommentServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("BizCommentService 删除评论计数")
class BizCommentServiceImplTest {

    @Mock
    private BizCommentMapper bizCommentMapper;
    @Mock
    private UgcPostMapper ugcPostMapper;
    @Mock
    private I18nUtil i18nUtil;

    private BizCommentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new BizCommentServiceImpl(bizCommentMapper, ugcPostMapper,
                null, null, null, null, null, i18nUtil);
    }

    private BizComment comment(Long parentId) {
        BizComment comment = new BizComment();
        comment.setId(1L);
        comment.setUserId(10L);
        comment.setTargetId(20L);
        comment.setParentId(parentId);
        return comment;
    }

    @Test
    @DisplayName("删除一级评论时按 1 + 被删除回复数 扣减评论数")
    void deleteRootCommentShouldDecrementByRemovedReplies() {
        when(bizCommentMapper.selectPostCommentById(1L)).thenReturn(comment(null));
        when(bizCommentMapper.deleteRepliesByParent(1L, 10L)).thenReturn(2);
        when(bizCommentMapper.softDeleteByUser(1L, 10L)).thenReturn(1);

        service.deleteComment(1L, 10L);

        verify(ugcPostMapper).decrementCommentCountBy(20L, 3);
    }

    @Test
    @DisplayName("删除回复时仅扣减 1 条评论数")
    void deleteReplyShouldDecrementByOne() {
        when(bizCommentMapper.selectPostCommentById(1L)).thenReturn(comment(9L));
        when(bizCommentMapper.softDeleteByUser(1L, 10L)).thenReturn(1);

        service.deleteComment(1L, 10L);

        verify(ugcPostMapper).decrementCommentCountBy(20L, 1);
    }
}