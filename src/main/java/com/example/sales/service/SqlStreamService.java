package com.example.sales.service;

import com.example.sales.dto.SqlStreamEvent;
import com.example.sales.dto.SqlWorkflowState;
import com.example.sales.dto.SqlWorkflowStatus;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 阶段 6 第 2 节 SSE 流式管理服务（对照原项目 GraphServiceImpl）：
 * 负责给每次流式查询分配 runId、在 ConcurrentHashMap 中登记会话与取消开关、
 * 用后台线程池异步驱动 SqlWorkflowService，并在客户端断连或主动调 /stop 时立即中止后续循环。
 */
@Service
public class SqlStreamService {

    private static final long DEFAULT_TIMEOUT_MS = 120_000L;
    private static final Logger log = LoggerFactory.getLogger(SqlStreamService.class);

    private final SqlWorkflowService sqlWorkflowService;
    private final ConcurrentHashMap<String, StreamSession> activeStreams = new ConcurrentHashMap<>();
    private final ExecutorService executorService;
    private final long emitterTimeoutMs;

    @Autowired
    public SqlStreamService(SqlWorkflowService sqlWorkflowService) {
        this(sqlWorkflowService, DEFAULT_TIMEOUT_MS, Executors.newCachedThreadPool());
    }

    SqlStreamService(SqlWorkflowService sqlWorkflowService, long emitterTimeoutMs, ExecutorService executorService) {
        this.sqlWorkflowService = sqlWorkflowService;
        this.emitterTimeoutMs = emitterTimeoutMs;
        this.executorService = executorService;
    }

    /**
     * 启动一次 SSE 流式 Text-to-SQL 查询（入口卫语句、登记与回调注册已预先搭好）。
     */
    public SseEmitter startStream(String question, String requestedRunId) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question must not be blank.");
        }
        String runId = (requestedRunId == null || requestedRunId.isBlank())
                ? UUID.randomUUID().toString()
                : requestedRunId.trim();

        SseEmitter emitter = new SseEmitter(emitterTimeoutMs);
        StreamSession session = new StreamSession(runId, emitter);
        StreamSession existing = activeStreams.putIfAbsent(runId, session);
        if (existing != null) {
            throw new IllegalArgumentException("runId is already active: " + runId);
        }

        emitter.onCompletion(() -> cleanupSession(runId, false));
        emitter.onTimeout(() -> cleanupSession(runId, true));
        emitter.onError(ex -> cleanupSession(runId, true));

        log.info("SSE stream started: runId={}, activeStreams={}", runId, activeStreams.size());
        // 立刻发送首帧 CONNECTED，让客户端第一时间拿到本次运行 runId（便于随时调 /stop）
        sendEvent(session, SqlStreamEvent.progress(runId, "CONNECTED", 0, "Stream connected.", null));
        executorService.submit(() -> runWorkflowAsync(session, question));
        return emitter;
    }

    /**
     * 客户端主动点击“停止”时调用：根据 runId 查找在线会话、拉起取消开关并立即收尾 SSE。
     */
    public boolean stopStream(String runId) {
        if (runId == null || runId.isBlank()) {
            return false;
        }
        StreamSession session = activeStreams.get(runId);
        if (session == null) {
            return false;
        }
        session.cancel();
        finishCancelled(session);
        return true;
    }

    /**
     * 在后台线程中执行状态机，并把最终状态（result / error）与结束帧（complete）推给客户端。
     */
    void runWorkflowAsync(StreamSession session, String question) {
        try {
            SqlWorkflowState state = sqlWorkflowService.run(
                    question,
                    LocalDate.now(),
                    SqlWorkflowService.DEFAULT_MAX_RETRIES,
                    session.runId(),
                    session.cancelledFlag(),
                    event -> sendEvent(session, event));

            if (state.getStatus() == SqlWorkflowStatus.COMPLETED) {
                sendEvent(session, SqlStreamEvent.result(
                        session.runId(),
                        state.getRetryCount(),
                        state.getCurrentSql(),
                        state.getQueryResult()));
            } else if (state.getStatus() == SqlWorkflowStatus.REJECTED
                    || state.getStatus() == SqlWorkflowStatus.FAILED) {
                sendEvent(session, SqlStreamEvent.error(
                        session.runId(),
                        state.getStatus().name(),
                        state.getRetryCount(),
                        state.getMessage()));
            } else if (state.getStatus() == SqlWorkflowStatus.CANCELLED) {
                sendEvent(session, SqlStreamEvent.error(
                        session.runId(),
                        "CANCELLED",
                        state.getRetryCount(),
                        state.getMessage()));
            }
        } catch (RuntimeException e) {
            log.error("Streaming workflow failed. runId={}", session.runId(), e);
            sendEvent(session, SqlStreamEvent.error(
                    session.runId(),
                    "ERROR",
                    0,
                    "LLM service failed or timed out."));
        } finally {
            finishStream(session);
        }
    }

    public int activeStreamCount() {
        return activeStreams.size();
    }

    void sendEvent(StreamSession session, SqlStreamEvent event) {
        if (session.isClosed() || (session.isCancelled() && !"CANCELLED".equals(event.step()))) {
            return;
        }
        try {
            session.emitter().send(SseEmitter.event()
                    .id(session.runId())
                    .name(event.eventType())
                    .data(event));
            if (!"CONNECTED".equals(event.step())
                    && !"COMPLETE".equals(event.step())
                    && session.markFirstWorkflowEvent()) {
                log.info("SSE first workflow event: runId={}, step={}, firstEventMs={}",
                        session.runId(), event.step(), session.elapsedMs());
            }
        } catch (IOException | IllegalStateException e) {
            // 浏览器断开连接时写出一定会抛 IOException / AsyncRequestNotUsableException：
            // 立刻标记取消并清理，阻止工作流线程继续发下一轮大模型请求
            log.info("Client disconnected while sending SSE event. runId={}, step={}", session.runId(), event.step());
            session.cancel();
            cleanupSession(session.runId(), true);
        }
    }

    void finishCancelled(StreamSession session) {
        sendEvent(session, SqlStreamEvent.error(session.runId(), "CANCELLED", 0, "Stream cancelled by client."));
        finishStream(session);
    }

    void finishStream(StreamSession session) {
        if (!session.markClosed()) {
            activeStreams.remove(session.runId(), session);
            return;
        }
        try {
            session.emitter().send(SseEmitter.event()
                    .id(session.runId())
                    .name("complete")
                    .data(SqlStreamEvent.complete(session.runId(), "COMPLETE", 0)));
            session.emitter().complete();
        } catch (IOException | IllegalStateException ignored) {
            // 客户端已提前关闭连接时无需再重复报错
        } finally {
            activeStreams.remove(session.runId(), session);
            log.info("SSE stream closed: runId={}, cancelled={}, totalMs={}, activeStreams={}",
                    session.runId(), session.isCancelled(), session.elapsedMs(), activeStreams.size());
        }
    }

    private void cleanupSession(String runId, boolean markCancelled) {
        StreamSession session = activeStreams.remove(runId);
        if (session == null) {
            return;
        }
        if (markCancelled) {
            session.cancel();
        }
        if (session.markClosed()) {
            try {
                session.emitter().complete();
            } catch (IllegalStateException ignored) {
                // emitter 已完成时直接忽略
            }
        }
    }

    @PreDestroy
    void shutdown() {
        executorService.shutdownNow();
    }

    static final class StreamSession {

        private final String runId;
        private final SseEmitter emitter;
        private final long startedAtNanos = System.nanoTime();
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final AtomicBoolean firstWorkflowEventLogged = new AtomicBoolean(false);

        StreamSession(String runId, SseEmitter emitter) {
            this.runId = runId;
            this.emitter = emitter;
        }

        String runId() {
            return runId;
        }

        SseEmitter emitter() {
            return emitter;
        }

        AtomicBoolean cancelledFlag() {
            return cancelled;
        }

        long elapsedMs() {
            return (System.nanoTime() - startedAtNanos) / 1_000_000;
        }

        boolean markFirstWorkflowEvent() {
            return firstWorkflowEventLogged.compareAndSet(false, true);
        }

        void cancel() {
            cancelled.set(true);
        }

        boolean isCancelled() {
            return cancelled.get();
        }

        boolean isClosed() {
            return closed.get();
        }

        boolean markClosed() {
            return closed.compareAndSet(false, true);
        }
    }
}
