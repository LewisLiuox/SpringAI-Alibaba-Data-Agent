package com.example.sales.dto;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 阶段 6 Text-to-SQL 状态机的“共享黑板”（对应 LangGraph / StateGraph 中的 OverAllState）：
 * 每个节点只读取自己需要的输入字段，并把新产出写回这个状态对象。
 */
public class SqlWorkflowState {

    private final String question;
    private final LocalDate referenceDate;
    private final int maxRetries;
    private final String runId;
    private final AtomicBoolean cancelled;
    private final Consumer<SqlStreamEvent> eventConsumer;

    private String schemaPrompt;
    private String evidence;

    private Nl2SqlAction planAction;
    private String currentSql;
    private String lastFailedSql;
    private String lastError;
    private int retryCount;

    private String message;
    private SqlQueryResult queryResult;
    private SqlWorkflowStatus status;
    private int llmCallCount;
    private int promptTokens;
    private int completionTokens;
    private long totalElapsedMs;
    private final List<String> trace = new ArrayList<>();

    public SqlWorkflowState(String question, LocalDate referenceDate, int maxRetries) {
        this(question, referenceDate, maxRetries, "sync", new AtomicBoolean(false), event -> {
        });
    }

    public SqlWorkflowState(
            String question,
            LocalDate referenceDate,
            int maxRetries,
            String runId,
            AtomicBoolean cancelled,
            Consumer<SqlStreamEvent> eventConsumer) {
        this.question = question;
        this.referenceDate = referenceDate;
        this.maxRetries = maxRetries;
        this.runId = runId;
        this.cancelled = cancelled == null ? new AtomicBoolean(false) : cancelled;
        this.eventConsumer = eventConsumer == null ? event -> {
        } : eventConsumer;
    }

    public String getRunId() {
        return runId;
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    public void emitProgress(String step, String message) {
        emitProgress(step, message, null);
    }

    public void emitProgress(String step, String message, String sql) {
        eventConsumer.accept(SqlStreamEvent.progress(runId, step, retryCount, message, sql));
    }

    public String getQuestion() {
        return question;
    }

    public LocalDate getReferenceDate() {
        return referenceDate;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public String getSchemaPrompt() {
        return schemaPrompt;
    }

    public void setSchemaPrompt(String schemaPrompt) {
        this.schemaPrompt = schemaPrompt;
    }

    public String getEvidence() {
        return evidence;
    }

    public void setEvidence(String evidence) {
        this.evidence = evidence;
    }

    public Nl2SqlAction getPlanAction() {
        return planAction;
    }

    public void setPlanAction(Nl2SqlAction planAction) {
        this.planAction = planAction;
    }

    public String getCurrentSql() {
        return currentSql;
    }

    public void setCurrentSql(String currentSql) {
        this.currentSql = currentSql;
    }

    public String getLastFailedSql() {
        return lastFailedSql;
    }

    public void setLastFailedSql(String lastFailedSql) {
        this.lastFailedSql = lastFailedSql;
    }

    public String getLastError() {
        return lastError;
    }

    public void setLastError(String lastError) {
        this.lastError = lastError;
    }

    public int getRetryCount() {
        return retryCount;
    }

    public void setRetryCount(int retryCount) {
        this.retryCount = retryCount;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public SqlQueryResult getQueryResult() {
        return queryResult;
    }

    public void setQueryResult(SqlQueryResult queryResult) {
        this.queryResult = queryResult;
    }

    public SqlWorkflowStatus getStatus() {
        return status;
    }

    public void setStatus(SqlWorkflowStatus status) {
        this.status = status;
    }

    public int getLlmCallCount() {
        return llmCallCount;
    }

    public int getPromptTokens() {
        return promptTokens;
    }

    public int getCompletionTokens() {
        return completionTokens;
    }

    public long getTotalElapsedMs() {
        return totalElapsedMs;
    }

    public void setTotalElapsedMs(long totalElapsedMs) {
        this.totalElapsedMs = totalElapsedMs;
    }

    public void recordLlmUsage(int promptTokens, int completionTokens) {
        this.llmCallCount++;
        this.promptTokens += Math.max(0, promptTokens);
        this.completionTokens += Math.max(0, completionTokens);
    }

    public List<String> getTrace() {
        return List.copyOf(trace);
    }

    public void addTrace(String event) {
        trace.add(event);
    }

    public void markCompleted() {
        this.status = SqlWorkflowStatus.COMPLETED;
        addTrace("COMPLETED");
    }

    public void markRejected(String message) {
        this.status = SqlWorkflowStatus.REJECTED;
        this.message = message;
        addTrace("REJECTED");
    }

    public void markFailed(String message) {
        this.status = SqlWorkflowStatus.FAILED;
        this.message = message;
        addTrace("FAILED");
    }

    public void markCancelled() {
        this.status = SqlWorkflowStatus.CANCELLED;
        this.message = "Workflow cancelled by client.";
        addTrace("CANCELLED");
    }
}
