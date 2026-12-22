package com.qinhu.oasis.ugc.mapper;

import com.qinhu.oasis.ugc.dto.CommentVO;
import com.qinhu.oasis.ugc.entity.BizComment;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 评价/评论 MyBatis Mapper 接口（XML 模式，对应 biz_comment 表）
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
public interface BizCommentMapper {

    /**
     * 插入新评论（useGeneratedKeys 回填 id）
     *
     * @param comment 评论实体
     * @return 影响行数
     */
    int insert(BizComment comment);

    /**
     * 根据用户ID + 目标查询已有评论（用于去重）
     *
     * @param userId     用户ID
     * @param targetId   目标ID
     * @param targetType 目标类型
     * @return 已存在的评论，未找到时返回 null
     */
    BizComment selectByUserAndTarget(@Param("userId") Long userId,
                                    @Param("targetId") Long targetId,
                                    @Param("targetType") int targetType);

    /**
     * 更新已有评论（内容/评分/图片）
     *
     * @param comment 评论实体（必须含 id）
     * @return 影响行数
     */
    int updateById(BizComment comment);

    /**
     * 统计指定目标的有效评论平均分
     *
     * @param targetId   目标ID
     * @param targetType 目标类型
     * @return 平均分（无评论时返回 null）
     */
    Double avgRating(@Param("targetId") Long targetId, @Param("targetType") int targetType);

    /**
     * 分页查询指定目标的一级评论（LEFT JOIN sys_user 获取作者信息）
     *
     * @param targetId   目标 ID
     * @param targetType 目标类型
     * @param offset     偏移量
     * @param size       每页条数
     * @return 评论 VO 列表
     */
    List<CommentVO> selectByTarget(@Param("targetId") Long targetId,
                                   @Param("targetType") int targetType,
                                   @Param("offset") int offset,
                                   @Param("size") int size);

    /**
     * 统计指定目标的一级评论总数
     *
     * @param targetId   目标 ID
     * @param targetType 目标类型
     * @return 总条数
     */
    long countByTarget(@Param("targetId") Long targetId, @Param("targetType") int targetType);

    int softDeleteByUser(@Param("id") Long id, @Param("userId") Long userId);

    int deleteRepliesByParent(@Param("parentId") Long parentId, @Param("userId") Long userId);

    BizComment selectPostCommentById(@Param("id") Long id);

    /** 按订单查询唯一的一级译员评价（包括已删除项，防止复用订单重新刷评）。 */
    BizComment selectByOrderId(@Param("orderId") Long orderId);

    BizComment selectCommentById(@Param("id") Long id, @Param("targetType") int targetType);

    /**
     * 按 ID 查询有效评论并对该行加排他锁，用于译员回复前串行化同一评价的回复写入
     *
     * @param id         评论 ID
     * @param targetType 目标类型
     * @return 评论实体，不存在或无效时返回 null
     */
    BizComment selectCommentByIdForUpdate(@Param("id") Long id, @Param("targetType") int targetType);

    /**
     * 统计某条一级评价下仍有效的译员回复条数
     *
     * @param parentId 一级评价 ID
     * @return 有效回复条数
     */
    int countInterpreterReplies(@Param("parentId") Long parentId);

    /**
     * 当前读：取出译员全部有效一级评价的评分（锁定读，加共享锁），用于评分重算
     * <p>只统计订单仍为已完成、归属合法、未删除、状态正常且评分 1~5 的一级评价；
     * 锁定读不受可重复读事务旧快照影响，总能读到最新已提交数据。</p>
     *
     * @param targetId   译员档案 ID
     * @param targetType 目标类型（固定为 5）
     * @return 有效评分列表（按评论 ID 升序）
     */
    List<Integer> selectValidRatingListForUpdate(@Param("targetId") Long targetId,
                                                 @Param("targetType") int targetType);

    List<CommentVO> selectRepliesByRootIds(@Param("rootIds") List<Long> rootIds);
}
