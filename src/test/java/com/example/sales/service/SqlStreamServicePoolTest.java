package com.example.sales.service;

import com.example.sales.controller.GlobalExceptionHandler;
import com.example.sales.controller.SalesController;
import com.example.sales.dto.SqlQueryResult;
import com.example.sales.dto.SqlWorkflowState;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 阶段 7 A1 并发线程池与拒绝保护测试：
 * 验证自定义 ThreadPoolExecutor 的核心参数、命名线程前缀、队列打满后 AbortPolicy 触发清理以及 503 映射。
 */
class SqlStreamServicePoolTest {

    @Test
    void createsBoundedNamedThreadPoolWithAbortPolicy() throws Exception {
        ExecutorService executor = SqlStreamService.createStreamExecutor();
        try {
            ThreadPoolExecutor pool = assertInstanceOf(ThreadPoolExecutor.class, executor);
            assertEquals(SqlStreamService.CORE_POOL_SIZE, pool.getCorePoolSize());
            assertEquals(SqlStreamService.MAX_POOL_SIZE, pool.getMaximumPoolSize());
            assertEquals(SqlStreamService.KEEP_ALIVE_SECONDS, pool.getKeepAliveTime(TimeUnit.SECONDS));
            assertEquals(SqlStreamService.QUEUE_CAPACITY, pool.getQueue().remainingCapacity());
            assertInstanceOf(ThreadPoolExecutor.AbortPolicy.class, pool.getRejectedExecutionHandler());

            Future<String> threadNameFuture = pool.submit(() -> Thread.currentThread().getName());
            String threadName = threadNameFuture.get(5, TimeUnit.SECONDS);
            assertTrue(threadName.startsWith(SqlStreamService.THREAD_NAME_PREFIX),
                    "Expected thread name to start with '" + SqlStreamService.THREAD_NAME_PREFIX + "', got: " + threadName);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void rejectsOverflowRequestsCleansActiveStreamsAndMapsTo503() throws Exception {
        SqlWorkflowService workflowService = mock(SqlWorkflowService.class);
        CountDownLatch enteredFirstTask = new CountDownLatch(1);
        CountDownLatch releaseWorkers = new CountDownLatch(1);

        when(workflowService.run(anyString(), any(LocalDate.class), anyInt(), anyString(), any(AtomicBoolean.class), any()))
                .thenAnswer(invocation -> {
                    String runId = invocation.getArgument(3);
                    if ("run-1".equals(runId)) {
                        enteredFirstTask.countDown();
                        releaseWorkers.await(5, TimeUnit.SECONDS);
                    }
                    SqlWorkflowState state = new SqlWorkflowState("q", LocalDate.of(2026, 12, 24), 2);
                    state.setCurrentSql("SELECT 1");
                    state.setQueryResult(new SqlQueryResult(List.of("c"), List.of()));
                    state.markCompleted();
                    return state;
                });

        // 构造极小饱和池（core=1, max=1, queue=1）：第 1 个占线程、第 2 个占队列、第 3 个必触发 AbortPolicy
        ThreadPoolExecutor tinyPool = new ThreadPoolExecutor(
                1,
                1,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1),
                new ThreadPoolExecutor.AbortPolicy());
        SqlStreamService service = new SqlStreamService(workflowService, 120_000L, tinyPool);

        try {
            SseEmitter emitter1 = service.startStream("question 1", "run-1");
            assertNotNull(emitter1);
            assertTrue(enteredFirstTask.await(5, TimeUnit.SECONDS));

            SseEmitter emitter2 = service.startStream("question 2", "run-2");
            assertNotNull(emitter2);
            assertEquals(2, service.activeStreamCount());

            assertThrows(RejectedExecutionException.class,
                    () -> service.startStream("question 3", "run-3"));
            // 被拒绝的任务必须立刻撤回 activeStreams 占坑，绝不泄漏
            assertEquals(2, service.activeStreamCount());

            // 验证 GlobalExceptionHandler 能将拒绝异常映射为 HTTP 503 Service Unavailable
            MockMvc mockMvc = MockMvcBuilders
                    .standaloneSetup(new SalesController(
                            mock(SalesService.class),
                            mock(SalesIntentExtractor.class),
                            mock(TextToSqlService.class),
                            service))
                    .setControllerAdvice(new GlobalExceptionHandler())
                    .build();
            mockMvc.perform(get("/api/sales/nl2sql/stream")
                            .param("question", "question 4")
                            .param("runId", "run-4"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.message").value("Stream service is busy, please retry later."));
            assertEquals(2, service.activeStreamCount());
        } finally {
            releaseWorkers.countDown();
            long deadline = System.currentTimeMillis() + 3_000L;
            while (service.activeStreamCount() > 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            assertEquals(0, service.activeStreamCount());
            service.shutdown();
        }
    }
}
