package com.example.sales.service;

import com.example.sales.dto.GeneratedSqlPlan;
import com.example.sales.dto.Nl2SqlAction;
import com.example.sales.dto.SqlQueryResult;
import com.example.sales.dto.SqlStreamEvent;
import com.example.sales.dto.SqlWorkflowState;
import com.example.sales.dto.TableMetadata;
import com.example.sales.exception.LlmGatewayException;
import com.example.sales.security.AuthContextHolder;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ResponseEntity;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 阶段 6 第 1 节：带自愈重试与同 SQL 熔断的 Text-to-SQL 状态机编排服务。
 * 通过共享黑板 SqlWorkflowState 串联“准备上下文 -> 生成/修复 SQL -> 安全检查与只读执行 -> 路由决策”。
 */
@Service
public class SqlWorkflowService {

    static final int DEFAULT_MAX_RETRIES = 2;
    static final List<String> ALLOWED_TABLES = List.of("products", "orders", "order_items");

    private static final Logger log = LoggerFactory.getLogger(SqlWorkflowService.class);

    private final ChatClient chatClient;
    private final SchemaMetadataService schemaMetadataService;
    private final SqlSafetyValidator sqlSafetyValidator;
    private final ReadOnlySqlExecutor readOnlySqlExecutor;
    private final KnowledgeRetrievalService knowledgeRetrievalService;

    public SqlWorkflowService(
            ChatClient.Builder chatClientBuilder,
            SchemaMetadataService schemaMetadataService,
            SqlSafetyValidator sqlSafetyValidator,
            ReadOnlySqlExecutor readOnlySqlExecutor) {
        this(chatClientBuilder, schemaMetadataService, sqlSafetyValidator, readOnlySqlExecutor, null);
    }

    @Autowired
    public SqlWorkflowService(
            ChatClient.Builder chatClientBuilder,
            SchemaMetadataService schemaMetadataService,
            SqlSafetyValidator sqlSafetyValidator,
            ReadOnlySqlExecutor readOnlySqlExecutor,
            KnowledgeRetrievalService knowledgeRetrievalService) {
        this.chatClient = chatClientBuilder.build();
        this.schemaMetadataService = schemaMetadataService;
        this.sqlSafetyValidator = sqlSafetyValidator;
        this.readOnlySqlExecutor = readOnlySqlExecutor;
        this.knowledgeRetrievalService = knowledgeRetrievalService;
    }

    public SqlWorkflowState run(String question) {
        return run(question, LocalDate.now(), DEFAULT_MAX_RETRIES);
    }

    public SqlWorkflowState run(String question, LocalDate today, int maxRetries) {
        return run(question, today, maxRetries, "sync", new AtomicBoolean(false), event -> {
        });
    }

    public SqlWorkflowState run(
            String question,
            LocalDate today,
            int maxRetries,
            String runId,
            AtomicBoolean cancelled,
            Consumer<SqlStreamEvent> eventConsumer) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question must not be blank.");
        }
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries must not be negative.");
        }
        LocalDate referenceDate = today == null ? LocalDate.now() : today;
        String resolvedRunId = (runId == null || runId.isBlank()) ? "sync" : runId;
        SqlWorkflowState state = new SqlWorkflowState(
                question, referenceDate, maxRetries, resolvedRunId, cancelled, eventConsumer);
        executeGraphLoop(state);
        return state;
    }

    /**
     * 评测对照专用：绕过动态 RAG 检索，直接注入固定口径文本（如 NO_RAG 或 FULL_RULES），用于同一组问题对比。
     */
    SqlWorkflowState runWithFixedEvidence(String question, LocalDate today, int maxRetries, String fixedEvidence) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question must not be blank.");
        }
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries must not be negative.");
        }
        LocalDate referenceDate = today == null ? LocalDate.now() : today;
        SqlWorkflowState state = new SqlWorkflowState(question, referenceDate, maxRetries);
        state.setEvidence(fixedEvidence == null ? KnowledgeRetrievalService.DEFAULT_EVIDENCE : fixedEvidence);
        executeGraphLoop(state);
        return state;
    }

    /**
     * 核心状态流转循环：串联“准备上下文 -> 生成/修复 SQL -> 安全校验与执行 -> 成功/拒答/重试/熔断收口”。
     */
    void executeGraphLoop(SqlWorkflowState state) {
        long workflowStartNanos = System.nanoTime();
        try {
            if (state.isCancelled()) {
                state.markCancelled();
                return;
            }
            prepareContextNode(state);
            while (true) {
                if (state.isCancelled()) {
                    state.markCancelled();
                    return;
                }
                generateSqlNode(state);
                if (state.isCancelled()) {
                    state.markCancelled();
                    return;
                }
                if (state.getPlanAction() == Nl2SqlAction.REJECT) {
                    state.markRejected(state.getMessage());
                    return;
                }
                else {
                    if (state.getCurrentSql() == null || state.getCurrentSql().isBlank()) {
                        state.markFailed("LLM return an empty SQL.");
                        return;
                    }
                    if (state.getRetryCount() > 0 && isSameSql(state.getLastFailedSql(), state.getCurrentSql())) {
                        state.addTrace("FUSE_SAME_SQL");
                        state.emitProgress("FUSE_SAME_SQL", "SQL repair repeated the same failed SQL.", state.getCurrentSql());
                        state.markFailed("SQL repair repeated the same failed SQL.");
                        return;
                    }
                    Optional<String> error = validateAndExecuteNode(state);
                    if (error.isEmpty()) {
                        state.markCompleted();
                        return;
                    }
                    if (error.isPresent()) {
                        if (state.getRetryCount() < state.getMaxRetries()) {
                            state.setRetryCount(state.getRetryCount() + 1);
                            state.setLastFailedSql(state.getCurrentSql());
                            state.setLastError(error.get());
                            state.addTrace("RETRY#" + state.getRetryCount());
                            state.emitProgress("RETRY", "SQL failed, retrying #" + state.getRetryCount(), state.getCurrentSql());
                        }
                        else {
                            state.setLastError(error.get());
                            state.markFailed("Reached max SQL retry attempts: " + error.get());
                            return;
                        }
                    }
                }
            }
        } finally {
            long totalMs = (System.nanoTime() - workflowStartNanos) / 1_000_000;
            state.setTotalElapsedMs(totalMs);
            log.info("Workflow finished: runId={}, status={}, retryCount={}, llmCalls={}, promptTokens={}, completionTokens={}, elapsedMs={}, trace={}",
                    state.getRunId(),
                    state.getStatus(),
                    state.getRetryCount(),
                    state.getLlmCallCount(),
                    state.getPromptTokens(),
                    state.getCompletionTokens(),
                    totalMs,
                    state.getTrace());
        }
    }

    private void prepareContextNode(SqlWorkflowState state) {
        long startNanos = System.nanoTime();
        List<String> allowedTables = AuthContextHolder.resolveAllowedTables(ALLOWED_TABLES);
        List<TableMetadata> tables = schemaMetadataService.loadAllowedTables(allowedTables);
        state.setSchemaPrompt(schemaMetadataService.formatPromptSchema(tables));
        String evidence;
        if (state.getEvidence() != null) {
            evidence = state.getEvidence();
        } else {
            evidence = knowledgeRetrievalService == null
                    ? KnowledgeRetrievalService.defaultEvidenceFor(allowedTables)
                    : knowledgeRetrievalService.retrieveEvidence(state.getQuestion(), allowedTables);
            state.setEvidence(evidence);
        }
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
        log.info("Workflow context prepared: runId={}, tables={}, evidenceChars={}, elapsedMs={}",
                state.getRunId(), tables.size(), evidence.length(), elapsedMs);
        state.addTrace("PREPARE_CONTEXT");
        state.emitProgress("PREPARE_CONTEXT", "Loaded schema metadata for " + tables.size() + " allowed tables.");
    }

    private void generateSqlNode(SqlWorkflowState state) {
        String systemPrompt = state.getLastError() == null
                ? buildNewSqlPrompt(state)
                : buildRepairSqlPrompt(state);

        long startNanos = System.nanoTime();
        ResponseEntity<ChatResponse, GeneratedSqlPlan> responseEntity;
        try {
            responseEntity = chatClient.prompt()
                    .system(systemPrompt)
                    .user(state.getQuestion())
                    .call()
                    .responseEntity(GeneratedSqlPlan.class);
        } catch (RuntimeException e) {
            if (SalesIntentExtractor.hasCause(e, JsonProcessingException.class)) {
                throw new LlmGatewayException("Failed to parse generated SQL plan from LLM response.", e);
            }
            throw e;
        }

        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
        recordTokenUsage(state, responseEntity.response());
        GeneratedSqlPlan plan = responseEntity.entity();
        int attempt = state.getRetryCount() + 1;
        logLlmAttempt(state.getRunId(), attempt, responseEntity.response(), plan, elapsedMs);
        if (plan == null || plan.action() == null) {
            throw new LlmGatewayException("LLM returned an empty or incomplete SQL plan.");
        }

        state.setPlanAction(plan.action());
        state.setCurrentSql(plan.sql());
        state.setMessage(plan.message());
        state.addTrace("GENERATE_SQL#" + attempt);
        state.emitProgress(
                "GENERATE_SQL",
                "Generated SQL attempt #" + attempt,
                plan.sql());
    }

    private Optional<String> validateAndExecuteNode(SqlWorkflowState state) {
        long startNanos = System.nanoTime();
        List<String> allowedTables = AuthContextHolder.resolveAllowedTables(ALLOWED_TABLES);
        Optional<String> validationError = sqlSafetyValidator.findValidationError(state.getCurrentSql(), allowedTables);
        if (validationError.isPresent()) {
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
            log.warn("SQL safety check failed: runId={}, retry={}, elapsedMs={}, reason={}",
                    state.getRunId(), state.getRetryCount(), elapsedMs, validationError.get());
            state.addTrace("CHECK_FAILED");
            state.emitProgress("CHECK_FAILED", validationError.get(), state.getCurrentSql());
            return validationError;
        }

        try {
            SqlQueryResult result = readOnlySqlExecutor.execute(state.getCurrentSql(), allowedTables);
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
            log.info("SQL executed: runId={}, retry={}, rows={}, elapsedMs={}",
                    state.getRunId(), state.getRetryCount(), result.rows().size(), elapsedMs);
            state.setQueryResult(result);
            state.addTrace("EXECUTE_SUCCESS");
            state.emitProgress("EXECUTE_SUCCESS", "Read-only SQL query succeeded.", state.getCurrentSql());
            return Optional.empty();
        } catch (IllegalArgumentException | IllegalStateException e) {
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
            log.warn("SQL execution failed: runId={}, retry={}, elapsedMs={}, reason={}",
                    state.getRunId(), state.getRetryCount(), elapsedMs, e.getMessage());
            state.addTrace("EXECUTE_FAILED");
            state.emitProgress("EXECUTE_FAILED", e.getMessage(), state.getCurrentSql());
            return Optional.of(e.getMessage());
        }
    }

    private static void recordTokenUsage(SqlWorkflowState state, ChatResponse response) {
        Usage usage = (response == null || response.getMetadata() == null)
                ? null
                : response.getMetadata().getUsage();
        int promptTokens = (usage == null || usage.getPromptTokens() == null) ? 0 : usage.getPromptTokens();
        int completionTokens = (usage == null || usage.getCompletionTokens() == null) ? 0 : usage.getCompletionTokens();
        state.recordLlmUsage(promptTokens, completionTokens);
    }

    private static void logLlmAttempt(
            String runId,
            int attempt,
            ChatResponse response,
            GeneratedSqlPlan plan,
            long elapsedMs) {
        String model = (response == null || response.getMetadata() == null)
                ? "unknown"
                : response.getMetadata().getModel();
        Usage usage = (response == null || response.getMetadata() == null)
                ? null
                : response.getMetadata().getUsage();
        Integer promptTokens = usage == null ? null : usage.getPromptTokens();
        Integer completionTokens = usage == null ? null : usage.getCompletionTokens();
        log.info("Workflow LLM generated: runId={}, attempt={}, model={}, action={}, elapsedMs={}, promptTokens={}, completionTokens={}, sql={}",
                runId,
                attempt,
                model,
                plan == null ? null : plan.action(),
                elapsedMs,
                promptTokens,
                completionTokens,
                plan == null ? null : plan.sql());
    }

    static boolean isSameSql(String firstSql, String secondSql) {
        if (firstSql == null || secondSql == null) {
            return false;
        }
        return normalizeSql(firstSql).equals(normalizeSql(secondSql));
    }

    private static String normalizeSql(String sql) {
        return sql.trim().replaceAll("\\s+", " ");
    }

    private static String buildNewSqlPrompt(SqlWorkflowState state) {
        return """
                你是精通 H2 SQL 的只读数据分析助手，请根据 Schema 和业务口径生成单条 H2 SELECT 查询。
                当前系统日期：%s

                ## 业务口径
                %s

                ## 允许访问的数据库 Schema
                %s

                ## 严格规则
                1. 只能使用上面 Schema 中明确出现的表名、列名和外键关联。
                2. action 为 EXECUTE 时，sql 只能是单条只读 SELECT（禁写操作、禁分号、禁 '?' 占位符、禁 ```sql 围栏），未指定条数时加 LIMIT 100。
                3. 若要求删改数据、询问未授权表或与商品/订单销量无关，action 设为 REJECT，sql 填 null，用中文在 message 说明原因。
                """.formatted(state.getReferenceDate(), state.getEvidence(), state.getSchemaPrompt());
    }

    private static String buildRepairSqlPrompt(SqlWorkflowState state) {
        return """
                你是精通 H2 SQL 的 SQL 修复工程师。上一轮生成的 SQL 未通过检查或执行报错，请根据错误原因修正为合法的 H2 只读 SELECT。
                当前系统日期：%s

                ## 业务口径
                %s

                ## 允许访问的数据库 Schema
                %s

                ## 上一轮失败的 SQL
                %s

                ## 失败原因
                %s

                请只修复错误并返回合法的 GeneratedSqlPlan（不要重复输出一模一样的错误 SQL）。
                """.formatted(
                state.getReferenceDate(),
                state.getEvidence(),
                state.getSchemaPrompt(),
                state.getLastFailedSql(),
                state.getLastError());
    }
}
