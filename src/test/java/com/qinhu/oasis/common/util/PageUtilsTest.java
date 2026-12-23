package com.qinhu.oasis.common.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("PageUtils 分页参数规范化")
class PageUtilsTest {

    @Test
    @DisplayName("非法页码统一回到第 1 页")
    void normalizeInvalidPage() {
        assertThat(PageUtils.normalizePage(0)).isEqualTo(1);
        assertThat(PageUtils.normalizePage(-5)).isEqualTo(1);
        assertThat(PageUtils.normalizePage(3)).isEqualTo(3);
    }

    @Test
    @DisplayName("非法 size 使用默认值，超大 size 截断为 100")
    void normalizeSize() {
        assertThat(PageUtils.normalizeSize(0)).isEqualTo(10);
        assertThat(PageUtils.normalizeSize(-1)).isEqualTo(10);
        assertThat(PageUtils.normalizeSize(0, 20)).isEqualTo(20);
        assertThat(PageUtils.normalizeSize(101)).isEqualTo(100);
        assertThat(PageUtils.normalizeSize(25)).isEqualTo(25);
    }

    @Test
    @DisplayName("offset 按钳制后的参数计算且大页码不溢出")
    void offsetCalculation() {
        assertThat(PageUtils.offset(1, 10)).isZero();
        assertThat(PageUtils.offset(3, 20)).isEqualTo(40);
        assertThat(PageUtils.offset(0, 0)).isZero();
        assertThat(PageUtils.offset(-2, -3)).isZero();
        assertThat(PageUtils.offset(Integer.MAX_VALUE, 100)).isEqualTo(Integer.MAX_VALUE);
    }
}