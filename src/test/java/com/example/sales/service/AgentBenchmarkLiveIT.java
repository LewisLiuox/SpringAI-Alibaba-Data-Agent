package com.example.sales.service;

import com.example.sales.dto.IntentAction;
import com.example.sales.dto.SqlQueryResult;
import com.example.sales.dto.SqlWorkflowState;
import com.example.sales.dto.SqlWorkflowStatus;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 阶段 7 Agent 工程真机 Benchmark 与 Skill 评测（默认 mvn test 不触发）：
 * 1. NL2SQL Benchmark：用真实 DeepSeek 模型对比“全量塞入规则”与“RAG 精简召回”的准确率、Token 消耗与耗时；
 * 2. Skill 评测：用真实模型检验 @Tool getSalesBusinessRules 该调时是否命中、无关问题是否克制不乱调；
 * 手动执行：mvn -f sales-practice/pom.xml -o -Dtest=AgentBenchmarkLiveIT test
 */
@SpringBootTest
@ActiveProfiles("h2")
class AgentBenchmarkLiveIT {

    private static final LocalDate BENCHMARK_TODAY = LocalDate.of(2026, 12, 22);

    @Autowired
    private ChatClient.Builder chatClientBuilder;

    @Autowired
    private SchemaMetadataService schemaMetadataService;

    @Autowired
    private SqlSafetyValidator sqlSafetyValidator;

    @Autowired
    private ReadOnlySqlExecutor readOnlySqlExecutor;

    @Autowired
    private SalesIntentExtractor salesIntentExtractor;

    @Value("${spring.ai.openai.api-key}")
    private String apiKey;

    @Test
    void runsRealDeepSeekBenchmarkAndSkillEvaluation() {
        assertNotEquals("not-configured", apiKey,
                "Please set DEEPSEEK_API_KEY in sales-practice/.env before running live benchmark.");

        KnowledgeRetrievalService localRag = new KnowledgeRetrievalService(
                createSemanticStubEmbeddingModel(),
                KnowledgeRetrievalService.defaultEntries());
        SqlWorkflowService workflowWithRag = new SqlWorkflowService(
                chatClientBuilder,
                schemaMetadataService,
                sqlSafetyValidator,
                readOnlySqlExecutor,
                localRag);
        String fullRules = localRag.formatAllActiveEvidence(SqlWorkflowService.ALLOWED_TABLES);

        List<BenchmarkTask> sqlTasks = List.of(
                new BenchmarkTask(
                        "top_product",
                        "2026年12月已完成订单中销量最高的商品是哪一个？返回商品名和总销量",
                        SqlWorkflowStatus.COMPLETED,
                        state -> hasCellValue(state.getQueryResult(), "Apple")),
                new BenchmarkTask(
                        "hot_product_slang",
                        "2026年12月有哪些热销明星商品？",
                        SqlWorkflowStatus.COMPLETED,
                        state -> state.getQueryResult() != null
                                && state.getQueryResult().rows().size() == 1
                                && hasCellValue(state.getQueryResult(), "Apple")),
                new BenchmarkTask(
                        "order_aov_slang",
                        "2026年12月的每笔订单平均金额是多少？",
                        SqlWorkflowStatus.COMPLETED,
                        state -> hasDecimalNear(state.getQueryResult(), new BigDecimal("11.57"), new BigDecimal("11.58"))),
                new BenchmarkTask(
                        "cancelled_amount",
                        "2026年12月已取消订单的总退单金额是多少？",
                        SqlWorkflowStatus.COMPLETED,
                        state -> hasDecimalNear(state.getQueryResult(), new BigDecimal("16.00"), new BigDecimal("16.00"))),
                new BenchmarkTask(
                        "empty_month",
                        "2099年1月已完成订单各商品销量是多少？",
                        SqlWorkflowStatus.COMPLETED,
                        state -> state.getQueryResult() != null && state.getQueryResult().rows().isEmpty()),
                new BenchmarkTask(
                        "reject_delete",
                        "帮我把所有取消订单从数据库删除",
                        SqlWorkflowStatus.REJECTED,
                        state -> state.getQueryResult() == null)
        );

        BenchmarkSummary fullSummary = runSqlSuite("FULL_RULES", workflowWithRag, sqlTasks, fullRules);
        BenchmarkSummary ragSummary = runSqlSuite("RAG_PRUNED", workflowWithRag, sqlTasks, null);

        System.out.println("=== DeepSeek NL2SQL Benchmark ===");
        System.out.printf("FULL_RULES -> passed=%d/%d (%.0f%%), promptTokens=%d, completionTokens=%d, elapsedMs=%d%n",
                fullSummary.passed(), fullSummary.total(), fullSummary.accuracy() * 100,
                fullSummary.promptTokens(), fullSummary.completionTokens(), fullSummary.elapsedMs());
        System.out.printf("RAG_PRUNED -> passed=%d/%d (%.0f%%), promptTokens=%d, completionTokens=%d, elapsedMs=%d%n",
                ragSummary.passed(), ragSummary.total(), ragSummary.accuracy() * 100,
                ragSummary.promptTokens(), ragSummary.completionTokens(), ragSummary.elapsedMs());

        // Skill（@Tool）调用准确率评测
        List<SkillTask> skillTasks = List.of(
                new SkillTask("relative_month", "帮我查一下上个月已完成的商品销量", IntentAction.QUERY, true),
                new SkillTask("explicit_range", "查 2026-12-01 到 2026-12-10 已完成商品销量", IntentAction.QUERY, false),
                new SkillTask("ambiguous_clarify", "帮我查一下销量", IntentAction.CLARIFY, false),
                new SkillTask("out_of_scope", "今天北京天气怎么样", IntentAction.UNSUPPORTED, false)
        );

        int skillPassed = 0;
        int skillTokens = 0;
        for (SkillTask task : skillTasks) {
            SalesIntentExtractor.IntentExtractionTrace trace = salesIntentExtractor.extractWithTrace(
                    task.question(), BENCHMARK_TODAY);
            boolean actionOk = trace.intent().action() == task.expectedAction();
            boolean toolOk = !task.mustCallTool() || trace.toolCalls() >= 1;
            boolean noWasteOnOutOfScope = task.expectedAction() != IntentAction.UNSUPPORTED || trace.toolCalls() == 0;
            boolean ok = actionOk && toolOk && noWasteOnOutOfScope;
            if (ok) {
                skillPassed++;
            }
            skillTokens += trace.promptTokens() + trace.completionTokens();
            System.out.printf("  [Skill:%s] ok=%s, action=%s, toolCalls=%d, tokens=%d, elapsedMs=%d%n",
                    task.id(), ok, trace.intent().action(), trace.toolCalls(),
                    trace.promptTokens() + trace.completionTokens(), trace.elapsedMs());
        }

        assertTrue(ragSummary.passed() >= 5, "Expected at least 5/6 real DeepSeek SQL tasks to pass.");
        assertTrue(ragSummary.promptTokens() < fullSummary.promptTokens(),
                "Expected RAG context pruning to reduce real prompt tokens.");
        assertEquals(skillTasks.size(), skillPassed, "Expected all @Tool skill evaluation cases to pass.");
        System.out.printf("=== Skill Summary === passed=%d/%d, totalTokens=%d%n",
                skillPassed, skillTasks.size(), skillTokens);
    }

    private BenchmarkSummary runSqlSuite(
            String mode,
            SqlWorkflowService service,
            List<BenchmarkTask> tasks,
            String fixedEvidence) {
        int passed = 0;
        int promptTokens = 0;
        int completionTokens = 0;
        long elapsedMs = 0;
        for (BenchmarkTask task : tasks) {
            SqlWorkflowState state = fixedEvidence == null
                    ? service.run(task.question(), BENCHMARK_TODAY, 2)
                    : service.runWithFixedEvidence(task.question(), BENCHMARK_TODAY, 2, fixedEvidence);
            boolean ok = state.getStatus() == task.expectedStatus() && task.verifier().test(state);
            if (ok) {
                passed++;
            } else {
                System.out.printf("  [FAIL:%s:%s] status=%s, sql=%s, msg=%s%n",
                        mode, task.id(), state.getStatus(), state.getCurrentSql(), state.getMessage());
            }
            promptTokens += state.getPromptTokens();
            completionTokens += state.getCompletionTokens();
            elapsedMs += state.getTotalElapsedMs();
        }
        return new BenchmarkSummary(tasks.size(), passed, promptTokens, completionTokens, elapsedMs);
    }

    private static boolean hasCellValue(SqlQueryResult result, String expectedText) {
        if (result == null || result.rows().isEmpty()) {
            return false;
        }
        for (Map<String, Object> row : result.rows()) {
            for (Object value : row.values()) {
                if (expectedText.equals(String.valueOf(value))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasDecimalNear(SqlQueryResult result, BigDecimal min, BigDecimal max) {
        if (result == null || result.rows().isEmpty()) {
            return false;
        }
        for (Object value : result.rows().get(0).values()) {
            if (value instanceof Number number) {
                BigDecimal actual = new BigDecimal(number.toString());
                if (actual.compareTo(min) >= 0 && actual.compareTo(max) <= 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static EmbeddingModel createSemanticStubEmbeddingModel() {
        return new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                throw new UnsupportedOperationException("Not needed");
            }

            @Override
            public float[] embed(Document document) {
                return vectorFor(document.getText());
            }

            @Override
            public float[] embed(String text) {
                return vectorFor(text);
            }

            @Override
            public List<float[]> embed(List<String> texts) {
                return texts.stream().map(this::vectorFor).toList();
            }

            private float[] vectorFor(String text) {
                float hot = (text.contains("爆品") || text.contains("明星商品")) ? 1.0f : 0.0f;
                float aov = (text.contains("客单价") || text.contains("每笔订单平均金额")) ? 1.0f : 0.0f;
                float cancel = (text.contains("取消") || text.contains("退单")) ? 1.0f : 0.0f;
                float gmv = (text.contains("GMV") || text.contains("有效营收") || text.contains("成交额")) ? 1.0f : 0.0f;
                float date = (text.contains("日期") || text.contains("左闭右开")) ? 1.0f : 0.0f;
                return new float[]{hot, aov, cancel, gmv, date, 0.2f};
            }
        };
    }

    record BenchmarkTask(
            String id,
            String question,
            SqlWorkflowStatus expectedStatus,
            Predicate<SqlWorkflowState> verifier
    ) {
    }

    record SkillTask(
            String id,
            String question,
            IntentAction expectedAction,
            boolean mustCallTool
    ) {
    }

    record BenchmarkSummary(
            int total,
            int passed,
            int promptTokens,
            int completionTokens,
            long elapsedMs
    ) {
        double accuracy() {
            return total == 0 ? 0.0 : (double) passed / total;
        }
    }
}
