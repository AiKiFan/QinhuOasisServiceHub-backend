package com.qinhu.oasis.ugc.service.impl;

import cn.hutool.json.JSONUtil;
import com.qinhu.oasis.common.constant.CommentTargetType;
import com.qinhu.oasis.common.constant.OrderStatus;
import com.qinhu.oasis.common.constant.OrderType;
import com.qinhu.oasis.interpreter.mapper.InterpreterOrderMapper;
import com.qinhu.oasis.tourism.entity.BizOrder;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.PageResult;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.util.PageUtils;
import com.qinhu.oasis.interpreter.entity.InterpreterProfile;
import com.qinhu.oasis.interpreter.mapper.InterpreterProfileMapper;
import com.qinhu.oasis.interpreter.service.impl.InterpreterScoreService;
import com.qinhu.oasis.restaurant.mapper.RestaurantMapper;
import com.qinhu.oasis.restaurant.service.RestaurantService;
import com.qinhu.oasis.ugc.dto.CommentVO;
import com.qinhu.oasis.ugc.dto.CreateCommentReq;
import com.qinhu.oasis.ugc.entity.BizComment;
import com.qinhu.oasis.ugc.mapper.BizCommentMapper;
import com.qinhu.oasis.ugc.mapper.UgcPostMapper;
import com.qinhu.oasis.ugc.service.BizCommentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 评价/评论业务服务实现
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BizCommentServiceImpl implements BizCommentService {

    /** 评论默认正常状态 */
    private static final int COMMENT_STATUS_NORMAL = 1;
    /** 每条一级译员评价最多允许的译员回复条数 */
    private static final int MAX_INTERPRETER_REPLIES_PER_REVIEW = 1;
    /** 评价配图数量上限（与 CreateCommentReq 上的 @Size 保持一致，服务层兜底校验） */
    private static final int MAX_REVIEW_IMAGES = 3;

    private final BizCommentMapper bizCommentMapper;
    private final UgcPostMapper ugcPostMapper;
    private final InterpreterProfileMapper interpreterProfileMapper;
    private final InterpreterScoreService interpreterScoreService;
    private final InterpreterOrderMapper interpreterOrderMapper;
    private final RestaurantMapper restaurantMapper;
    private final RestaurantService restaurantService;
    private final I18nUtil i18nUtil;

    /** 允许的 UGC 图片前缀所属 bucket；FileStorageService 上传后返回 "/{bucket}/{objectName}" */
    @Value("${minio.buckets.ugc-images:qosh-ugc-images}")
    private String ugcImagesBucket = "qosh-ugc-images";

    /** MinIO 对外访问地址，用于兼容历史上以绝对地址落库的图片；为空时只接受相对路径 */
    @Value("${minio.endpoint:}")
    private String minioEndpoint = "";

    @Override
    @Transactional(rollbackFor = Exception.class)
    public CommentVO createComment(CreateCommentReq req, Long userId) {
        if (req.getTargetType() == CommentTargetType.INTERPRETER_ORDER) {
            throw new BizException(ResultCode.REVIEW_USE_PROFILE, i18nUtil.msg(ResultCode.REVIEW_USE_PROFILE));
        }
        if (req.getTargetType() == CommentTargetType.INTERPRETER) {
            return req.getParentId() == null ? createInterpreterReview(req, userId)
                    : replyToInterpreterReview(req, userId);
        }
        // 其他业务沿用现有评论写入逻辑
        BizComment existing = CommentTargetType.POST == req.getTargetType()
                ? null
                : bizCommentMapper.selectByUserAndTarget(userId, req.getTargetId(), req.getTargetType());

        boolean isNew = (existing == null);
        if (isNew) {
            // 首次评价：插入新记录
            BizComment comment = new BizComment();
            comment.setUserId(userId);
            comment.setTargetId(req.getTargetId());
            comment.setTargetType(req.getTargetType());
            comment.setContent(req.getContent());
            comment.setRating(req.getRating());
            comment.setImages(req.getImages() != null ? JSONUtil.toJsonStr(req.getImages()) : null);
            comment.setParentId(resolveRootParentId(req));
            comment.setReplyToUserId(req.getReplyToUserId());
            // 仅译员评价通过订单绑定 order_id（createInterpreterReview 单独处理）；
            // 餐厅/攻略/车位等评论一律不写，避免占用 uk_order_id 阻断该订单的真实译员评价
            comment.setOrderId(null);
            comment.setStatus(COMMENT_STATUS_NORMAL);
            bizCommentMapper.insert(comment);
        } else {
            // 已评价过：更新原记录
            existing.setContent(req.getContent());
            existing.setRating(req.getRating());
            existing.setImages(req.getImages() != null ? JSONUtil.toJsonStr(req.getImages()) : null);
            bizCommentMapper.updateById(existing);
        }

        // 评论攻略时同步更新 comment_count（仅首次）
        if (isNew && CommentTargetType.POST == req.getTargetType()) {
            ugcPostMapper.incrementCommentCount(req.getTargetId());
        }

        // 同步更新目标评分（餐厅/译员）
        syncRating(req.getTargetId(), req.getTargetType(), isNew);
        if (req.getTargetType() == CommentTargetType.RESTAURANT) {
            restaurantService.refreshRankScore(req.getTargetId());
        }

        // 返回评论详情
        List<CommentVO> results = bizCommentMapper.selectByTarget(
                req.getTargetId(), req.getTargetType(), 0, 1);
        if (!results.isEmpty()) {
            return results.get(0);
        }

        // 兜底
        CommentVO vo = new CommentVO();
        vo.setId(existing != null ? existing.getId() : null);
        vo.setUserId(userId);
        vo.setContent(req.getContent());
        vo.setRating(req.getRating());
        return vo;
    }

    /** 译员一级评价：订单归属、状态与档案三者一致；每单最多一条。 */
    private CommentVO createInterpreterReview(CreateCommentReq req, Long userId) {
        if (req.getOrderId() == null) {
            throw new BizException(ResultCode.REVIEW_ORDER_REQUIRED, i18nUtil.msg(ResultCode.REVIEW_ORDER_REQUIRED));
        }
        if (req.getRating() == null || req.getRating() < 1 || req.getRating() > 5) {
            throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg(ResultCode.PARAM_ERROR));
        }
        validateReviewImages(req.getImages());
        InterpreterProfile profile = interpreterProfileMapper.selectById(req.getTargetId());
        if (profile == null) {
            throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
        }
        if (userId.equals(profile.getUserId())) {
            throw new BizException(ResultCode.SELF_REVIEW_NOT_ALLOWED, i18nUtil.msg(ResultCode.SELF_REVIEW_NOT_ALLOWED));
        }
        BizOrder order = interpreterOrderMapper.selectById(req.getOrderId());
        if (order == null || order.getOrderType() == null || order.getOrderType() != OrderType.INTERPRETER) {
            throw new BizException(ResultCode.ORDER_NOT_EXIST, i18nUtil.msg(ResultCode.ORDER_NOT_EXIST));
        }
        if (!userId.equals(order.getUserId()) || !profile.getUserId().equals(order.getInterpreterId())) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
        }
        if (order.getStatus() == null || order.getStatus() != OrderStatus.COMPLETED) {
            throw new BizException(ResultCode.REVIEW_ORDER_NOT_COMPLETED,
                    i18nUtil.msg(ResultCode.REVIEW_ORDER_NOT_COMPLETED));
        }
        BizComment existing = bizCommentMapper.selectByOrderId(req.getOrderId());
        Long lockedProfileId;
        if (existing == null) {
            // 新建评价必须由译员确认收款，堵住不付款也能刷评；存量已有评价仍可在有效期内编辑
            if (order.getPaidAmount() == null || order.getPaidAmount().signum() <= 0) {
                throw new BizException(ResultCode.REVIEW_ORDER_NOT_PAID,
                        i18nUtil.msg(ResultCode.REVIEW_ORDER_NOT_PAID));
            }
            // 写评价前先锁译员档案行：同一译员的并发评价排队执行，并保证
            // 「档案行 → 订单/评价行」的统一加锁顺序，避免与取消协商路径互相等待
            lockedProfileId = interpreterScoreService.lockByProfileId(profile.getId());
            // 先条件锁定评价资格；插入或聚合失败时事务一并回滚。
            if (interpreterOrderMapper.markCommentedConditionally(req.getOrderId()) != 1) {
                throw new BizException(ResultCode.ORDER_ALREADY_COMMENTED,
                        i18nUtil.msg(ResultCode.ORDER_ALREADY_COMMENTED));
            }
            BizComment comment = new BizComment();
            comment.setUserId(userId);
            comment.setTargetId(profile.getId());
            comment.setTargetType(CommentTargetType.INTERPRETER);
            comment.setOrderId(order.getId());
            comment.setContent(req.getContent());
            comment.setRating(req.getRating());
            comment.setImages(req.getImages() == null ? null : JSONUtil.toJsonStr(req.getImages()));
            comment.setStatus(COMMENT_STATUS_NORMAL);
            bizCommentMapper.insert(comment);
            existing = comment;
        } else {
            if (!Objects.equals(existing.getUserId(), userId)
                    || !Objects.equals(existing.getTargetType(), CommentTargetType.INTERPRETER)
                    || !Objects.equals(existing.getTargetId(), profile.getId())
                    || existing.getDeleted() != null && existing.getDeleted() != 0
                    || existing.getStatus() != null && existing.getStatus() != COMMENT_STATUS_NORMAL) {
                throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
            }
            if (existing.getCreateTime() == null
                    || existing.getCreateTime().isBefore(LocalDateTime.now().minusDays(7))) {
                throw new BizException(ResultCode.REVIEW_EDIT_EXPIRED, i18nUtil.msg(ResultCode.REVIEW_EDIT_EXPIRED));
            }
            // 校验通过后再锁档案行并更新评价
            lockedProfileId = interpreterScoreService.lockByProfileId(profile.getId());
            existing.setContent(req.getContent());
            existing.setRating(req.getRating());
            existing.setImages(req.getImages() == null ? null : JSONUtil.toJsonStr(req.getImages()));
            if (bizCommentMapper.updateById(existing) != 1) {
                throw new BizException(ResultCode.ORDER_STATUS_INVALID, i18nUtil.msg(ResultCode.ORDER_STATUS_INVALID));
            }
        }
        // 当前读统计（FOR SHARE）并回写评分与评价数，避免可重复读旧快照覆盖并发评价结果
        interpreterScoreService.recalculateLocked(lockedProfileId);
        return commentResult(existing, req, userId);
    }

    private CommentVO replyToInterpreterReview(CreateCommentReq req, Long userId) {
        InterpreterProfile profile = interpreterProfileMapper.selectById(req.getTargetId());
        if (profile == null || !userId.equals(profile.getUserId())) {
            throw new BizException(ResultCode.REVIEW_INTERPRETER_REPLY_ONLY,
                    i18nUtil.msg(ResultCode.REVIEW_INTERPRETER_REPLY_ONLY));
        }
        if (req.getOrderId() != null || req.getRating() != null || req.getImages() != null) {
            throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg(ResultCode.PARAM_ERROR));
        }
        // 先锁一级评价行，串行化同一评价上的并发回复，避免回复条数上限被并发穿透
        BizComment root = bizCommentMapper.selectCommentByIdForUpdate(req.getParentId(), CommentTargetType.INTERPRETER);
        if (root == null || root.getParentId() != null || root.getOrderId() == null
                || !profile.getId().equals(root.getTargetId()) || root.getUserId() == null) {
            throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg(ResultCode.PARAM_ERROR));
        }
        if (bizCommentMapper.countInterpreterReplies(root.getId()) >= MAX_INTERPRETER_REPLIES_PER_REVIEW) {
            throw new BizException(ResultCode.REVIEW_REPLY_LIMITED,
                    i18nUtil.msg(ResultCode.REVIEW_REPLY_LIMITED));
        }
        BizOrder order = interpreterOrderMapper.selectById(root.getOrderId());
        if (order == null || order.getOrderType() == null || order.getOrderType() != OrderType.INTERPRETER
                || order.getStatus() == null || order.getStatus() != OrderStatus.COMPLETED
                || !Objects.equals(order.getUserId(), root.getUserId())
                || !Objects.equals(order.getInterpreterId(), userId)) {
            throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg(ResultCode.PARAM_ERROR));
        }
        BizComment reply = new BizComment();
        reply.setUserId(userId);
        reply.setTargetId(profile.getId());
        reply.setTargetType(CommentTargetType.INTERPRETER);
        reply.setParentId(root.getId());
        reply.setReplyToUserId(root.getUserId());
        reply.setContent(req.getContent());
        reply.setStatus(COMMENT_STATUS_NORMAL);
        bizCommentMapper.insert(reply);
        return commentResult(reply, req, userId);
    }

    /**
     * 校验译员评价配图：只允许本站 UGC bucket 上传产生的地址
     * <p>接受相对路径 {@code /{bucket}/{objectName}}（当前上传格式）与以配置的 MinIO 访问地址开头的
     * 历史绝对地址；外链、{@code javascript:}、{@code data:}、路径穿越等一律拒绝。</p>
     */
    private void validateReviewImages(List<String> images) {
        if (images == null) {
            return;
        }
        if (images.size() > MAX_REVIEW_IMAGES) {
            throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg(ResultCode.PARAM_ERROR));
        }
        for (String image : images) {
            if (!isAllowedReviewImage(image)) {
                throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg(ResultCode.PARAM_ERROR));
            }
        }
    }

    private boolean isAllowedReviewImage(String url) {
        if (url == null || url.isBlank() || !url.equals(url.trim())) {
            return false;
        }
        String bucket = (ugcImagesBucket == null || ugcImagesBucket.isBlank()) ? "qosh-ugc-images" : ugcImagesBucket;
        String relativePrefix = "/" + bucket + "/";
        String path;
        if (url.startsWith(relativePrefix)) {
            path = url;
        } else {
            String endpoint = minioEndpoint == null ? "" : minioEndpoint.trim().replaceAll("/+$", "");
            if (endpoint.isEmpty() || !url.startsWith(endpoint + relativePrefix)) {
                return false;
            }
            path = url.substring(endpoint.length());
        }
        String objectName = path.substring(relativePrefix.length());
        if (objectName.isEmpty() || objectName.endsWith("/")) {
            return false;
        }
        for (String segment : objectName.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)
                    || !segment.matches("[A-Za-z0-9._-]+")) {
                return false;
            }
        }
        return true;
    }

    private CommentVO commentResult(BizComment comment, CreateCommentReq req, Long userId) {
        CommentVO vo = new CommentVO();
        vo.setId(comment.getId());
        vo.setUserId(userId);
        vo.setOrderId(comment.getOrderId());
        vo.setParentId(comment.getParentId());
        vo.setReplyToUserId(comment.getReplyToUserId());
        vo.setContent(req.getContent());
        vo.setRating(comment.getRating());
        vo.setImages(comment.getImages());
        return vo;
    }

    /** 最小可信评论数 */
    private static final int BAYESIAN_C = 5;
    /** 全局默认平均分 */
    private static final double BAYESIAN_M = 3.5;

    /**
     * 重新统计并更新目标评分
     *
     * @param targetId   目标ID
     * @param targetType 目标类型
     * @param isNewReview 是否为首次评价（决定是否 +1 reviewCount）
     */
    private void syncRating(Long targetId, int targetType, boolean isNewReview) {
        Double avg = bizCommentMapper.avgRating(targetId, targetType);
        if (avg == null) return;

        BigDecimal rating = BigDecimal.valueOf(avg).setScale(2, java.math.RoundingMode.HALF_UP);

        if (targetType == CommentTargetType.RESTAURANT) {
            restaurantMapper.updateRating(targetId, rating);
            // 先查当前 review_count，再决定是否 +1
            Integer reviewCount = restaurantMapper.selectReviewCount(targetId);
            if (reviewCount == null) reviewCount = 0;
            if (isNewReview) {
                restaurantMapper.incrementReviewCount(targetId);
                reviewCount++; // Java 里同步 +1，确保 sortScore 用最新值
            }
            // 贝叶斯平均计算热度分数并更新
            double bayesian = bayesianRating(avg, reviewCount);
            double sortScore = bayesian * 20 + Math.log10(reviewCount + 1) * 10;
            restaurantMapper.updateSortScore(targetId, sortScore);
        }
    }

    /**
     * 贝叶斯平均评分：评论少时向全局平均分靠拢，评论多时使用真实评分
     * <p>公式：bayesian = (rating × n + C × M) / (n + C)</p>
     */
    private double bayesianRating(double rating, int reviewCount) {
        return (rating * reviewCount + BAYESIAN_C * BAYESIAN_M) / (reviewCount + BAYESIAN_C);
    }

    @Override
    public PageResult<CommentVO> listComments(Long targetId, Integer targetType, int page, int size) {
        if (targetType == null) {
            throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg(ResultCode.PARAM_ERROR));
        }
        int safeSize = PageUtils.normalizeSize(size);
        int offset = PageUtils.offset(page, safeSize);
        long total = bizCommentMapper.countByTarget(targetId, targetType);
        List<CommentVO> list = bizCommentMapper.selectByTarget(targetId, targetType, offset, safeSize);
        if ((CommentTargetType.POST == targetType || CommentTargetType.INTERPRETER == targetType)
                && !list.isEmpty()) {
            List<Long> rootIds = list.stream().map(CommentVO::getId).toList();
            Map<Long, List<CommentVO>> repliesByRoot = new HashMap<>();
            for (CommentVO reply : bizCommentMapper.selectRepliesByRootIds(rootIds)) {
                repliesByRoot.computeIfAbsent(reply.getParentId(), key -> new ArrayList<>()).add(reply);
            }
            for (CommentVO root : list) {
                List<CommentVO> replies = repliesByRoot.getOrDefault(root.getId(), List.of());
                root.setReplies(replies);
                root.setReplyCount(replies.size());
            }
        }
        return PageResult.of(total, list);
    }

    /** 将多级回复归属到一级评论，同时保留实际回复对象。 */
    private Long resolveRootParentId(CreateCommentReq req) {
        if (CommentTargetType.POST != req.getTargetType() || req.getParentId() == null) {
            return req.getParentId();
        }
        BizComment target = bizCommentMapper.selectPostCommentById(req.getParentId());
        if (target == null || !Objects.equals(target.getTargetId(), req.getTargetId())) {
            throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg(ResultCode.PARAM_ERROR));
        }
        Long rootId = target.getId();
        while (target.getParentId() != null) {
            target = bizCommentMapper.selectPostCommentById(target.getParentId());
            if (target == null || !Objects.equals(target.getTargetId(), req.getTargetId())) {
                throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg(ResultCode.PARAM_ERROR));
            }
            rootId = target.getId();
        }
        return rootId;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteComment(Long commentId, Long userId) {
        BizComment comment = bizCommentMapper.selectPostCommentById(commentId);
        if (comment == null || !userId.equals(comment.getUserId())) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
        }
        int removedReplies = 0;
        if (comment.getParentId() == null) {
            removedReplies = bizCommentMapper.deleteRepliesByParent(commentId, userId);
        }
        if (bizCommentMapper.softDeleteByUser(commentId, userId) <= 0) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
        }
        ugcPostMapper.decrementCommentCountBy(comment.getTargetId(), 1 + removedReplies);
    }
}
