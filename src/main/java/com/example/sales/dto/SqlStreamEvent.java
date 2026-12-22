package com.example.sales.dto;

/**
 * 阶段 6 第 2 节 SSE 流式推送的统一事件 DTO（对应原项目 GraphNodeResponse）：
 * 所有进度、结果、错误与完成通知复用同一个信封结构，外层配合 SSE eventType 标签分流。
 */
public record SqlStreamEvent(
        String runId,
        String eventType,
        String step,
        int attempt,
        String message,
        String sql,
        SqlQueryResult result
) {

    public static SqlStreamEvent progress(String runId, String step, int attempt, String message, String sql) {
        return new SqlStreamEvent(runId, "progress", step, attempt, message, sql, null);
    }

    public static SqlStreamEvent result(String runId, int attempt, String sql, SqlQueryResult result) {
        return new SqlStreamEvent(runId, "result", "COMPLETED", attempt, "Query executed successfully.", sql, result);
    }

    public static SqlStreamEvent error(String runId, String step, int attempt, String message) {
        return new SqlStreamEvent(runId, "error", step, attempt, message, null, null);
    }

    public static SqlStreamEvent complete(String runId, String step, int attempt) {
        return new SqlStreamEvent(runId, "complete", step, attempt, "Stream finished.", null, null);
    }
}
