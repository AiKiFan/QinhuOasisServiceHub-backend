package com.qinhu.oasis.common.constant;

import java.util.Set;

/**
 * 收藏目标类型常量，对应 {@code biz_user_favorite.target_type}
 *
 * <p><b>与 {@link CommentTargetType} 的区别：</b>两者是<b>两套独立的多态分类体系</b>，
 * 不可互相转换。</p>
 * <ul>
 *   <li>收藏（本类）使用<b>字符串</b>标识业务实体：
 *       {@code restaurant} / {@code interpreter} / {@code scenic} / {@code travel_guide}，
 *       因为收藏对象是"可长期存在的实体"，与前端路由、API 路径段直接对应。</li>
 *   <li>评论（{@link CommentTargetType}）使用<b>整型</b>标识，其中还包含
 *       {@code INTERPRETER_ORDER} / {@code PARKING_ORDER} 这类"订单"级目标，
 *       因为评价行为依附于一次具体交易。</li>
 * </ul>
 * <p>历史上二者同名字段类型不一致容易被误认为缺陷，实为设计使然；
 * 真正的风险在于收藏侧缺少白名单校验，非法值会被静默写入数据库或返回空列表。</p>
 *
 * @author AiKiFan
 * @date 2026-12-16
 */
public final class FavoriteTargetType {

    /** 餐厅 */
    public static final String RESTAURANT = "restaurant";
    /** 译员 */
    public static final String INTERPRETER = "interpreter";
    /** 景点 */
    public static final String SCENIC = "scenic";
    /** 攻略/动态 */
    public static final String TRAVEL_GUIDE = "travel_guide";

    /** 全部合法收藏类型，用于入参白名单校验 */
    public static final Set<String> SUPPORTED =
            Set.of(RESTAURANT, INTERPRETER, SCENIC, TRAVEL_GUIDE);

    private FavoriteTargetType() {
    }

    /**
     * 判断给定字符串是否为受支持的收藏类型
     *
     * @param targetType 待校验的类型值，可为 null
     * @return true 表示合法
     */
    public static boolean isSupported(String targetType) {
        return targetType != null && SUPPORTED.contains(targetType);
    }
}
