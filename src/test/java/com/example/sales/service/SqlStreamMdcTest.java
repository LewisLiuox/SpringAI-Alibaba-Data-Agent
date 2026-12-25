package com.example.sales.service;

import com.example.sales.dto.SqlQueryResult;
import com.example.sales.dto.SqlWorkflowState;
import com.example.sales.security.AuthContextHolder;
import com.example.sales.security.AuthPrincipal;
import com.example.sales.security.AuthRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 阶段 7 A2 跨线程 ThreadLocal / MDC 上下文透传与防污染测试：
 * 验证提交到线程池的任务能拿到提交线程的 runId，且即便中途抛异常，复用同一条工作线程时也不会串号污染下一任。
 */
class SqlStreamMdcTest {

    @AfterEach
    void clearCallerMdc() {
        MDC.clear();
        AuthContextHolder.clear();
    }

    @Test
    void propagatesMdcAcrossThreadsAndClearsWorkerEvenAfterException() throws Exception {
        ExecutorService singleWorkerPool = Executors.newSingleThreadExecutor();
        try {
            AtomicReference<String> firstTaskSeenRunId = new AtomicReference<>();
            MDC.put("runId", "req-100");

            Runnable wrappedFailingTask = SqlStreamService.wrapWithMdc(() -> {
                firstTaskSeenRunId.set(MDC.get("runId"));
                throw new IllegalStateException("Simulated worker crash");
            });

            Future<?> failedFuture = singleWorkerPool.submit(wrappedFailingTask);
            try {
                failedFuture.get(5, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // 预期捕获模拟的工作线程崩溃
            }

            // 第 1 次必须拿到提交线程传入的 req-100（不能跨线程丢失）
            assertEquals("req-100", firstTaskSeenRunId.get());

            // 同一条工作线程复用跑第 2 个无包装任务时，口袋必须已被 finally 清空，绝不能残留 req-100
            String leakedRunId = singleWorkerPool.submit(() -> MDC.get("runId")).get(5, TimeUnit.SECONDS);
            assertNull(leakedRunId, "Worker thread must clear MDC in finally even when task throws.");
        } finally {
            singleWorkerPool.shutdownNow();
        }
    }

    @Test
    void propagatesRunIdFromStartStreamToWorkflowWorkerWithoutLeakingCallerThread() throws Exception {
        SqlWorkflowService workflowService = mock(SqlWorkflowService.class);
        CountDownLatch workflowDone = new CountDownLatch(1);
        AtomicReference<String> workerRunId = new AtomicReference<>();

        when(workflowService.run(anyString(), any(LocalDate.class), anyInt(), anyString(), any(AtomicBoolean.class), any()))
                .thenAnswer(invocation -> {
                    workerRunId.set(MDC.get("runId"));
                    workflowDone.countDown();
                    SqlWorkflowState state = new SqlWorkflowState("q", LocalDate.of(2026, 12, 24), 2);
                    state.setCurrentSql("SELECT 1");
                    state.setQueryResult(new SqlQueryResult(List.of("c"), List.of()));
                    state.markCompleted();
                    return state;
                });

        ExecutorService singleWorkerPool = Executors.newSingleThreadExecutor();
        SqlStreamService service = new SqlStreamService(workflowService, 120_000L, singleWorkerPool);
        try {
            service.startStream("查销量", "mdc-run-1");

            // Tomcat 调用线程在 startStream 返回后必须保持干净，不能把 mdc-run-1 漏在主线程上
            assertNull(MDC.get("runId"));

            assertTrue(workflowDone.await(5, TimeUnit.SECONDS));
            assertEquals("mdc-run-1", workerRunId.get());
        } finally {
            service.shutdown();
        }
    }

    @Test
    void propagatesAuthPrincipalAcrossThreadsAndClearsWorkerEvenAfterException() throws Exception {
        ExecutorService singleWorkerPool = Executors.newSingleThreadExecutor();
        try {
            AtomicReference<AuthPrincipal> firstTaskSeenPrincipal = new AtomicReference<>();
            AuthContextHolder.set(new AuthPrincipal("catalog", AuthRole.CATALOG, List.of("products")));
            MDC.put("runId", "auth-run-1");

            Runnable wrappedFailingTask = SqlStreamService.wrapWithContext(() -> {
                firstTaskSeenPrincipal.set(AuthContextHolder.get());
                throw new IllegalStateException("Simulated auth worker crash");
            });

            Future<?> failedFuture = singleWorkerPool.submit(wrappedFailingTask);
            try {
                failedFuture.get(5, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // 预期捕获模拟的工作线程崩溃
            }

            assertEquals("catalog", firstTaskSeenPrincipal.get().clientId());
            assertEquals(AuthRole.CATALOG, firstTaskSeenPrincipal.get().role());
            assertEquals(List.of("products"), firstTaskSeenPrincipal.get().allowedTables());

            // 同一条工作线程复用跑下一单时，权限上下文与 MDC 都必须已被 finally 清空，绝不能把上一任身份留给下一个人
            AuthPrincipal leakedPrincipal = singleWorkerPool.submit(AuthContextHolder::get).get(5, TimeUnit.SECONDS);
            String leakedRunId = singleWorkerPool.submit(() -> MDC.get("runId")).get(5, TimeUnit.SECONDS);
            assertNull(leakedPrincipal, "Worker thread must clear AuthContextHolder in finally even when task throws.");
            assertNull(leakedRunId, "Worker thread must clear MDC in finally even when task throws.");
        } finally {
            singleWorkerPool.shutdownNow();
        }
    }
}
