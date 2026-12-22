package com.qinhu.oasis.interpreter.service;

import com.qinhu.oasis.common.constant.CommentTargetType;
import com.qinhu.oasis.interpreter.mapper.InterpreterProfileMapper;
import com.qinhu.oasis.interpreter.service.impl.InterpreterScoreService;
import com.qinhu.oasis.ugc.mapper.BizCommentMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InterpreterScoreServiceTest {

    private static final long PROFILE_ID = 55L;
    private static final long USER_ID = 200L;

    @Mock InterpreterProfileMapper profileMapper;
    @Mock BizCommentMapper bizCommentMapper;
    @InjectMocks InterpreterScoreService service;

    @Test void lockByProfileIdDelegatesAndPassesThroughNull() {
        when(profileMapper.lockById(PROFILE_ID)).thenReturn(PROFILE_ID);
        assertThat(service.lockByProfileId(PROFILE_ID)).isEqualTo(PROFILE_ID);
        verify(profileMapper).lockById(PROFILE_ID);

        assertThat(service.lockByProfileId(null)).isNull();
        verifyNoInteractions(bizCommentMapper);
    }

    @Test void lockByInterpreterUserIdDelegatesAndPassesThroughNull() {
        when(profileMapper.lockByUserId(USER_ID)).thenReturn(PROFILE_ID);
        assertThat(service.lockByInterpreterUserId(USER_ID)).isEqualTo(PROFILE_ID);
        verify(profileMapper).lockByUserId(USER_ID);

        assertThat(service.lockByInterpreterUserId(null)).isNull();
        verify(profileMapper, never()).lockByUserId(null);
    }

    @Test void recalculateAveragesWithHalfUpRoundingToTwoDecimals() {
        when(bizCommentMapper.selectValidRatingListForUpdate(PROFILE_ID, CommentTargetType.INTERPRETER))
                .thenReturn(List.of(5, 4));
        service.recalculateLocked(PROFILE_ID);
        verify(profileMapper).updateRatingAndCount(PROFILE_ID, new BigDecimal("4.50"), 2);

        // 13 / 3 = 4.333... → 4.33；14 / 3 = 4.666... → 4.67（HALF_UP 进位）
        when(bizCommentMapper.selectValidRatingListForUpdate(PROFILE_ID, CommentTargetType.INTERPRETER))
                .thenReturn(List.of(5, 4, 4));
        service.recalculateLocked(PROFILE_ID);
        verify(profileMapper).updateRatingAndCount(PROFILE_ID, new BigDecimal("4.33"), 3);

        when(bizCommentMapper.selectValidRatingListForUpdate(PROFILE_ID, CommentTargetType.INTERPRETER))
                .thenReturn(List.of(5, 5, 4));
        service.recalculateLocked(PROFILE_ID);
        verify(profileMapper).updateRatingAndCount(PROFILE_ID, new BigDecimal("4.67"), 3);

        // 全部为 4 分：结果固定两位小数 4.00
        when(bizCommentMapper.selectValidRatingListForUpdate(PROFILE_ID, CommentTargetType.INTERPRETER))
                .thenReturn(List.of(4, 4, 4, 4, 4, 4, 4, 4));
        service.recalculateLocked(PROFILE_ID);
        verify(profileMapper).updateRatingAndCount(PROFILE_ID, new BigDecimal("4.00"), 8);
    }

    @Test void recalculateResetsToZeroWhenNoValidRating() {
        when(bizCommentMapper.selectValidRatingListForUpdate(PROFILE_ID, CommentTargetType.INTERPRETER))
                .thenReturn(List.of());
        service.recalculateLocked(PROFILE_ID);
        verify(profileMapper).updateRatingAndCount(PROFILE_ID, new BigDecimal("0.00"), 0);

        when(bizCommentMapper.selectValidRatingListForUpdate(PROFILE_ID, CommentTargetType.INTERPRETER))
                .thenReturn(null);
        service.recalculateLocked(PROFILE_ID);
        verify(profileMapper, times(2)).updateRatingAndCount(PROFILE_ID, new BigDecimal("0.00"), 0);
    }

    @Test void recalculateSkipsWhenProfileIdIsNull() {
        service.recalculateLocked(null);
        verifyNoInteractions(bizCommentMapper, profileMapper);
        verify(profileMapper, never()).updateRatingAndCount(anyLong(), any(), anyInt());
    }
}