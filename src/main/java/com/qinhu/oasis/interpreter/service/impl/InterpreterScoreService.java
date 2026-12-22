package com.qinhu.oasis.interpreter.service.impl;

import com.qinhu.oasis.common.constant.CommentTargetType;
import com.qinhu.oasis.interpreter.mapper.InterpreterProfileMapper;
import com.qinhu.oasis.ugc.mapper.BizCommentMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 译员评分重算服务。
 *
 * <p>译员评分由 {@code biz_comment} 中「有效一级评价」（所属订单仍为已完成、未删除、状态正常、评分 1~5）
 * 实时汇总而来。为避免同一译员被并发评价、或评价与取消协商并发时，后提交的事务用可重复读旧快照统计
 * 覆盖先提交者的结果，所有会改变译员评分的路径统一按以下顺序串行化：</p>
 * <ol>
 *   <li>先对 {@code interpreter_profile} 的档案行加排他锁（SELECT ... FOR UPDATE），同一译员的评分写入排队执行；</li>
 *   <li>再用当前读（FOR SHARE）取出全部有效评分，锁定读总是读到最新已提交数据；</li>
 *   <li>按 HALF_UP 保留两位小数计算平均分与条数，回写 {@code rating} 与 {@code review_count}。</li>
 * </ol>
 *
 * <p>调用方必须处于事务中，且约定「先锁档案行，再改订单/评价」的统一加锁顺序，避免死锁：</p>
 * <ul>
 *   <li>评价新增 / 修改：{@code lockByProfileId} → 写评价 → {@code recalculateLocked}；</li>
 *   <li>取消协商（发起 / 同意 / 拒绝 / 撤回）：{@code lockByInterpreterUserId} → 改订单状态 → {@code recalculateLocked}。</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class InterpreterScoreService {

    private final InterpreterProfileMapper profileMapper;
    private final BizCommentMapper bizCommentMapper;

    /**
     * 锁定译员档案行（按档案 ID）。
     *
     * @param profileId 档案 ID
     * @return 档案 ID；null 入参或档案不存在时返回 null
     */
    public Long lockByProfileId(Long profileId) {
        if (profileId == null) {
            return null;
        }
        return profileMapper.lockById(profileId);
    }

    /**
     * 锁定译员档案行（按译员用户 ID）。
     *
     * @param interpreterUserId 译员用户 ID
     * @return 档案 ID；null 入参或档案不存在时返回 null
     */
    public Long lockByInterpreterUserId(Long interpreterUserId) {
        if (interpreterUserId == null) {
            return null;
        }
        return profileMapper.lockByUserId(interpreterUserId);
    }

    /**
     * 在已持有档案行锁的前提下，重算译员评分与评价总数并回写档案。
     *
     * @param profileId 已加锁的译员档案 ID；为 null 时不做任何处理
     */
    public void recalculateLocked(Long profileId) {
        if (profileId == null) {
            return;
        }
        List<Integer> ratings = bizCommentMapper.selectValidRatingListForUpdate(
                profileId, CommentTargetType.INTERPRETER);
        int count = ratings == null ? 0 : ratings.size();
        BigDecimal rating;
        if (count == 0) {
            rating = BigDecimal.ZERO.setScale(2);
        } else {
            long sum = 0L;
            for (Integer score : ratings) {
                sum += score;
            }
            rating = BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
        }
        profileMapper.updateRatingAndCount(profileId, rating, count);
    }
}