package com.qinhu.oasis.ugc.service;

import com.qinhu.oasis.common.constant.LikeTargetType;
import com.qinhu.oasis.common.constant.PostStatus;
import com.qinhu.oasis.common.constant.PostType;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.ugc.dto.CreatePostReq;
import com.qinhu.oasis.ugc.dto.PostDetailVO;
import com.qinhu.oasis.ugc.entity.UgcLike;
import com.qinhu.oasis.ugc.entity.UgcPost;
import com.qinhu.oasis.ugc.mapper.UgcLikeMapper;
import com.qinhu.oasis.ugc.mapper.UgcPostMapper;
import com.qinhu.oasis.ugc.service.impl.UgcPostServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("UgcPostService 浏览量、状态码与点赞幂等")
class UgcPostServiceImplTest {

    private static final Long USER_ID = 10L;
    private static final Long POST_ID = 20L;

    @Mock
    private UgcPostMapper ugcPostMapper;
    @Mock
    private UgcLikeMapper ugcLikeMapper;
    @Mock
    private I18nUtil i18nUtil;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @InjectMocks
    private UgcPostServiceImpl service;

    @BeforeEach
    void setUp() {
        when(i18nUtil.msg(any(ResultCode.class))).thenReturn("error");
    }

    private PostDetailVO detail() {
        PostDetailVO detail = new PostDetailVO();
        detail.setId(POST_ID);
        detail.setUserId(99L);
        detail.setStatus(PostStatus.PUBLISHED);
        detail.setIsPrivate(0);
        detail.setViewCount(5);
        return detail;
    }

    @Test
    @DisplayName("创建攻略返回详情但不增加浏览量")
    void createPostShouldNotIncrementViewCount() {
        CreatePostReq req = new CreatePostReq();
        req.setPostType(PostType.DYNAMIC);
        req.setTitle("标题");
        req.setContent("正文");
        doAnswer(inv -> {
            UgcPost post = inv.getArgument(0);
            post.setId(POST_ID);
            return 1;
        }).when(ugcPostMapper).insert(any(UgcPost.class));
        when(ugcPostMapper.selectDetailById(POST_ID)).thenReturn(detail());

        PostDetailVO result = service.createPost(req, USER_ID);

        assertThat(result.getViewCount()).isEqualTo(5);
        verify(ugcPostMapper, never()).incrementViewCount(any());
    }

    @Test
    @DisplayName("编辑攻略返回详情但不增加浏览量")
    void updatePostShouldNotIncrementViewCount() {
        UgcPost existing = new UgcPost();
        existing.setId(POST_ID);
        existing.setUserId(USER_ID);
        existing.setPostType(PostType.DYNAMIC);
        existing.setStatus(PostStatus.PUBLISHED);
        when(ugcPostMapper.selectEntityById(POST_ID)).thenReturn(existing);
        when(ugcPostMapper.selectDetailById(POST_ID)).thenReturn(detail());
        CreatePostReq req = new CreatePostReq();
        req.setPostType(PostType.DYNAMIC);
        req.setTitle("新标题");
        req.setContent("新正文");

        service.updateByUser(POST_ID, USER_ID, req);

        verify(ugcPostMapper, never()).incrementViewCount(any());
    }

    @Test
    @DisplayName("重复点赞被唯一索引忽略时不重复增加点赞数")
    void duplicateLikeShouldNotIncrementTwice() {
        when(ugcPostMapper.selectDetailById(POST_ID)).thenReturn(detail());
        when(ugcLikeMapper.selectByUserAndTarget(USER_ID, POST_ID, LikeTargetType.POST)).thenReturn(null);
        when(ugcLikeMapper.insertIgnore(any(UgcLike.class))).thenReturn(0);

        boolean liked = service.toggleLike(POST_ID, USER_ID);

        assertThat(liked).isTrue();
        verify(ugcPostMapper, never()).incrementLikeCount(any());
    }

    @Test
    @DisplayName("取消点赞仅在删除记录成功时扣减点赞数")
    void unlikeShouldDecrementOnlyWhenDeleteSucceeds() {
        when(ugcPostMapper.selectDetailById(POST_ID)).thenReturn(detail());
        when(ugcLikeMapper.selectByUserAndTarget(USER_ID, POST_ID, LikeTargetType.POST))
                .thenReturn(new UgcLike());
        when(ugcLikeMapper.delete(USER_ID, POST_ID, LikeTargetType.POST)).thenReturn(0);

        boolean liked = service.toggleLike(POST_ID, USER_ID);

        assertThat(liked).isFalse();
        verify(ugcPostMapper, never()).decrementLikeCount(any());
    }

    @Test
    @DisplayName("管理员发布状态不合法时返回内容状态错误码")
    void adminPublishShouldUsePostStatusInvalidCode() {
        UgcPost post = new UgcPost();
        post.setId(POST_ID);
        post.setStatus(PostStatus.PUBLISHED);
        when(ugcPostMapper.selectEntityById(POST_ID)).thenReturn(post);

        assertThatThrownBy(() -> service.adminPublish(POST_ID))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.POST_STATUS_INVALID);
    }
}