package com.qinhu.oasis.common.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link LoginUser} 线程级上下文单元测试
 * <p>重点验证 ThreadLocal 隔离性与清理逻辑，防止线程池复用导致用户串号</p>
 *
 * @author AiKiFan
 */
@DisplayName("LoginUser 线程级登录上下文")
class LoginUserTest {

    @AfterEach
    void tearDown() {
        LoginUser.clear();
    }

    @Test
    @DisplayName("未设置时 getUserId/getRole/get 均返回 null")
    void shouldReturnNullWhenNotSet() {
        assertThat(LoginUser.get()).isNull();
        assertThat(LoginUser.getUserId()).isNull();
        assertThat(LoginUser.getRole()).isNull();
    }

    @Test
    @DisplayName("set 后可读取 userId 与 role")
    void shouldExposeValuesAfterSet() {
        LoginUser.set(100L, 2);

        assertThat(LoginUser.getUserId()).isEqualTo(100L);
        assertThat(LoginUser.getRole()).isEqualTo(2);
        assertThat(LoginUser.get()).isNotNull();
    }

    @Test
    @DisplayName("clear 后上下文被彻底移除")
    void shouldClearContext() {
        LoginUser.set(100L, 2);

        LoginUser.clear();

        assertThat(LoginUser.get()).isNull();
        assertThat(LoginUser.getUserId()).isNull();
    }

    @Test
    @DisplayName("重复 set 覆盖为最新值")
    void shouldOverwritePreviousValue() {
        LoginUser.set(1L, 0);
        LoginUser.set(2L, 2);

        assertThat(LoginUser.getUserId()).isEqualTo(2L);
        assertThat(LoginUser.getRole()).isEqualTo(2);
    }

    @Test
    @DisplayName("不同线程之间上下文互相隔离，不串号")
    void shouldIsolateAcrossThreads() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        AtomicReference<Long> userA = new AtomicReference<>();
        AtomicReference<Long> userB = new AtomicReference<>();

        try {
            pool.submit(() -> {
                LoginUser.set(11L, 0);
                ready.countDown();
                await(go);
                userA.set(LoginUser.getUserId());
                LoginUser.clear();
            });
            pool.submit(() -> {
                LoginUser.set(22L, 2);
                ready.countDown();
                await(go);
                userB.set(LoginUser.getUserId());
                LoginUser.clear();
            });

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();

            assertThat(userA.get()).isEqualTo(11L);
            assertThat(userB.get()).isEqualTo(22L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("线程复用场景下 clear 可防止上一个请求的用户信息残留")
    void shouldNotLeakAcrossReusedThread() throws Exception {
        ExecutorService single = Executors.newSingleThreadExecutor();
        AtomicReference<Long> secondRequestUser = new AtomicReference<>(-1L);

        try {
            // 第一个请求：设置用户并正常清理
            single.submit(() -> {
                LoginUser.set(999L, 2);
                LoginUser.clear();
            }).get(5, TimeUnit.SECONDS);

            // 第二个请求复用同一线程：不应看到上一个请求的用户
            single.submit(() -> secondRequestUser.set(LoginUser.getUserId()))
                    .get(5, TimeUnit.SECONDS);

            assertThat(secondRequestUser.get()).isNull();
        } finally {
            single.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
