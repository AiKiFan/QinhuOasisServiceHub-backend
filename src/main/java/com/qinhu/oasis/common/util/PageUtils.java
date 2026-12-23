package com.qinhu.oasis.common.util;

/**
 * 分页参数规范化工具
 * <p>统一处理 page/size 的非法值与偏移量计算，避免负数、超大 size 与整数溢出。</p>
 */
public final class PageUtils {

    /** 默认每页条数 */
    public static final int DEFAULT_PAGE_SIZE = 10;
    /** 管理端默认每页条数 */
    public static final int DEFAULT_ADMIN_PAGE_SIZE = 20;
    /** 单页最大条数 */
    public static final int MAX_PAGE_SIZE = 100;

    private PageUtils() {
    }

    /**
     * 规范化页码：小于 1 时返回 1。
     */
    public static int normalizePage(int page) {
        return Math.max(page, 1);
    }

    /**
     * 规范化每页条数：小于 1 使用默认值 10，大于 100 截断为 100。
     */
    public static int normalizeSize(int size) {
        return normalizeSize(size, DEFAULT_PAGE_SIZE);
    }

    /**
     * 规范化每页条数：小于 1 使用指定默认值，大于 100 截断为 100。
     */
    public static int normalizeSize(int size, int defaultSize) {
        if (size < 1) {
            return Math.min(Math.max(defaultSize, 1), MAX_PAGE_SIZE);
        }
        return Math.min(size, MAX_PAGE_SIZE);
    }

    /**
     * 计算分页偏移量，使用 long 计算并限制在 int 范围内，避免溢出。
     */
    public static int offset(int page, int size) {
        return offset(page, size, DEFAULT_PAGE_SIZE);
    }

    /**
     * 按指定默认 size 计算分页偏移量。
     */
    public static int offset(int page, int size, int defaultSize) {
        int safePage = normalizePage(page);
        int safeSize = normalizeSize(size, defaultSize);
        long raw = (long) (safePage - 1) * safeSize;
        return (int) Math.min(raw, Integer.MAX_VALUE);
    }
}