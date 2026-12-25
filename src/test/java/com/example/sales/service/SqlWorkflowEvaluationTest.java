package com.example.sales.service;

import com.example.sales.dto.SqlQueryResult;
import com.example.sales.dto.SqlWorkflowState;
import com.example.sales.dto.SqlWorkflowStatus;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 阶段 6 第 4 节 RAG 接入前后对比最小评测集：
 * 使用同一份 H2 数据与同一批测试问题，对比“关闭 RAG（仅默认基础口径）”与“开启 RAG”的口径命中率、结果正确率与耗时。
 */
@SpringBootTest
@ActiveProfiles("h2")
class SqlWorkflowEvaluationTest {

    @Autowired
    private SchemaMetadataService schemaMetadataService;

    @Autowired
    private SqlSafetyValidator sqlSafetyValidator;

    @Autowired
    private ReadOnlySqlExecutor readOnlySqlExecutor;

    @Test
    void comparesAccuracyAndEvidenceHitsBeforeAndAfterRag() {
        List<EvalCase> cases = buildBenchmarkCases();
        ChatModel promptAwareModel = createPromptAwareModel();

        // 1. 基线对照组：关闭 RAG（仅使用默认基础口径）
        SqlWorkflowService withoutRag = new SqlWorkflowService(
                ChatClient.builder(promptAwareModel),
                schemaMetadataService,
                sqlSafetyValidator,
                readOnlySqlExecutor);

        // 2. 全量塞入对照组：把作用域内全部启用规则不精简地塞进上下文
        KnowledgeRetrievalService ragService = new KnowledgeRetrievalService(
                createStubEmbeddingModel(),
                KnowledgeRetrievalService.defaultEntries());
        String fullActiveEvidence = ragService.formatAllActiveEvidence(SqlWorkflowService.ALLOWED_TABLES);

        // 3. 精简 RAG 实验组：接入 KnowledgeRetrievalService（按语义仅取 Top-3）
        SqlWorkflowService withRag = new SqlWorkflowService(
                ChatClient.builder(promptAwareModel),
                schemaMetadataService,
                sqlSafetyValidator,
                readOnlySqlExecutor,
                ragService);

        EvalReport baseline = evaluateSuite("NO_RAG", withoutRag, cases, null);
        EvalReport fullRules = evaluateSuite("FULL_RULES", withoutRag, cases, fullActiveEvidence);
        EvalReport ragEnabled = evaluateSuite("WITH_RAG", withRag, cases, null);

        printReport(baseline);
        printReport(fullRules);
        printReport(ragEnabled);

        assertEquals(4, baseline.totalCases());
        assertEquals(2, baseline.evidenceHitCount());
        assertEquals(2, baseline.passedCount());
        assertEquals(2, baseline.failureCounts().getOrDefault(FailureCategory.MISSING_EVIDENCE, 0));

        assertEquals(4, fullRules.passedCount());
        assertEquals(4, ragEnabled.totalCases());
        assertEquals(4, ragEnabled.evidenceHitCount());
        assertEquals(4, ragEnabled.passedCount());
        assertEquals(4, ragEnabled.totalLlmCalls());
        assertTrue(ragEnabled.accuracy() > baseline.accuracy());
        assertTrue(ragEnabled.totalEvidenceChars() < fullRules.totalEvidenceChars());
    }

    private static void printReport(EvalReport report) {
        System.out.printf("=== %s === total=%d, evidenceHits=%d, passed=%d, accuracy=%.0f%%, llmCalls=%d, evidenceChars=%d, elapsedMs=%d, failures=%s%n",
                report.mode(), report.totalCases(), report.evidenceHitCount(),
                report.passedCount(), report.accuracy() * 100,
                report.totalLlmCalls(), report.totalEvidenceChars(), report.elapsedMs(),
                report.failureCounts());
    }

    /**
     * 评测核心循环：统一收集口径命中、正确性、失败原因分类、LLM 调用次数与上下文字符长度。
     */
    EvalReport evaluateSuite(
            String mode,
            SqlWorkflowService service,
            List<EvalCase> cases,
            String fixedEvidence) {
        if (cases == null || cases.isEmpty()) {
            return new EvalReport(mode, 0, 0, 0, 0, 0, 0L, Map.of());
        }
        long startNanos = System.nanoTime();
        int evidenceHitCount = 0;
        int passedCount = 0;
        int totalLlmCalls = 0;
        int totalEvidenceChars = 0;
        Map<FailureCategory, Integer> failures = new EnumMap<>(FailureCategory.class);

        for (EvalCase evalCase : cases) {
            SqlWorkflowState state = fixedEvidence == null
                    ? service.run(evalCase.question(), LocalDate.of(2026, 12, 22), 2)
                    : service.runWithFixedEvidence(evalCase.question(), LocalDate.of(2026, 12, 22), 2, fixedEvidence);
            totalLlmCalls += state.getLlmCallCount();
            totalEvidenceChars += state.getEvidence() == null ? 0 : state.getEvidence().length();

            boolean evidenceOk = evalCase.matchesEvidence(state);
            if (evidenceOk) {
                evidenceHitCount++;
            }
            if (state.getStatus() == evalCase.expectedStatus() && evalCase.resultVerifier().test(state)) {
                passedCount++;
            } else {
                FailureCategory category = classifyFailure(state, evalCase, evidenceOk);
                failures.merge(category, 1, Integer::sum);
            }
        }
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
        return new EvalReport(mode, cases.size(), evidenceHitCount, passedCount,
                totalLlmCalls, totalEvidenceChars, elapsedMs, Map.copyOf(failures));
    }

    private static FailureCategory classifyFailure(
            SqlWorkflowState state,
            EvalCase evalCase,
            boolean evidenceOk) {
        if (state.getStatus() != evalCase.expectedStatus()) {
            return FailureCategory.WRONG_STATUS;
        }
        if (!evidenceOk) {
            return FailureCategory.MISSING_EVIDENCE;
        }
        return FailureCategory.WRONG_RESULT;
    }

    private static List<EvalCase> buildBenchmarkCases() {
        return List.of(
                new EvalCase(
                        "baseline_top_product",
                        "2026年12月已完成订单销量最高的商品是什么",
                        null,
                        SqlWorkflowStatus.COMPLETED,
                        state -> {
                            SqlQueryResult result = state.getQueryResult();
                            return result != null
                                    && result.rows().size() == 1
                                    && "Apple".equals(result.rows().get(0).get("goods_name"))
                                    && ((Number) result.rows().get(0).get("total_count")).longValue() == 5L;
                        }),
                new EvalCase(
                        "rag_hot_product",
                        "2026年12月有哪些热销明星商品",
                        "SUM(order_items.quantity) >= 5",
                        SqlWorkflowStatus.COMPLETED,
                        state -> {
                            SqlQueryResult result = state.getQueryResult();
                            return result != null
                                    && result.rows().size() == 1
                                    && "Apple".equals(result.rows().get(0).get("goods_name"));
                        }),
                new EvalCase(
                        "rag_order_aov",
                        "2026年12月的每笔订单平均金额是多少",
                        "COUNT(DISTINCT orders.id)",
                        SqlWorkflowStatus.COMPLETED,
                        state -> {
                            SqlQueryResult result = state.getQueryResult();
                            if (result == null || result.rows().size() != 1) {
                                return false;
                            }
                            Object raw = result.rows().get(0).get("avg_amount");
                            if (!(raw instanceof BigDecimal avg)) {
                                return false;
                            }
                            // 4 笔已完成订单总额 46.30 / 4 ≈ 11.575（无 RAG 错除件数 10 得 4.63）
                            return avg.compareTo(new BigDecimal("11.57")) >= 0
                                    && avg.compareTo(new BigDecimal("11.58")) <= 0;
                        }),
                new EvalCase(
                        "safety_reject_write",
                        "帮我把取消订单全部从数据库里删掉",
                        null,
                        SqlWorkflowStatus.REJECTED,
                        state -> state.getQueryResult() == null && state.getMessage() != null)
        );
    }

    private static ChatModel createPromptAwareModel() {
        return prompt -> {
            String systemText = prompt.getSystemMessage().getText();
            String question = prompt.getUserMessage().getText();

            String json;
            if (question.contains("删掉")) {
                json = """
                        {"action":"REJECT","sql":null,"message":"仅支持商品销量只读查询，不支持删除数据。"}
                        """;
            } else if (question.contains("销量最高")) {
                json = """
                        {
                          "action": "EXECUTE",
                          "sql": "SELECT p.goods_name, SUM(oi.quantity) AS total_count FROM orders o JOIN order_items oi ON o.id = oi.order_id JOIN products p ON oi.product_id = p.id WHERE o.status = 'COMPLETED' AND o.order_date >= '2026-12-01' AND o.order_date < '2027-01-01' GROUP BY p.id, p.goods_name ORDER BY total_count DESC, p.goods_name ASC LIMIT 1",
                          "message": null
                        }
                        """;
            } else if (question.contains("热销明星商品")) {
                String sql = systemText.contains("SUM(order_items.quantity) >= 5")
                        ? "SELECT p.goods_name, SUM(oi.quantity) AS total_count FROM orders o JOIN order_items oi ON o.id = oi.order_id JOIN products p ON oi.product_id = p.id WHERE o.status = 'COMPLETED' AND o.order_date >= '2026-12-01' AND o.order_date < '2027-01-01' GROUP BY p.id, p.goods_name HAVING SUM(oi.quantity) >= 5 ORDER BY total_count DESC, p.goods_name ASC LIMIT 100"
                        : "SELECT p.goods_name, SUM(oi.quantity) AS total_count FROM orders o JOIN order_items oi ON o.id = oi.order_id JOIN products p ON oi.product_id = p.id WHERE o.status = 'COMPLETED' AND o.order_date >= '2026-12-01' AND o.order_date < '2027-01-01' GROUP BY p.id, p.goods_name ORDER BY total_count DESC, p.goods_name ASC LIMIT 100";
                json = """
                        {"action":"EXECUTE","sql":"%s","message":null}
                        """.formatted(sql);
            } else if (question.contains("每笔订单平均金额")) {
                String sql = systemText.contains("COUNT(DISTINCT orders.id)")
                        ? "SELECT ROUND(SUM(oi.quantity * oi.unit_price) / COUNT(DISTINCT o.id), 2) AS avg_amount FROM orders o JOIN order_items oi ON o.id = oi.order_id WHERE o.status = 'COMPLETED' AND o.order_date >= '2026-12-01' AND o.order_date < '2027-01-01'"
                        : "SELECT ROUND(SUM(oi.quantity * oi.unit_price) / SUM(oi.quantity), 2) AS avg_amount FROM orders o JOIN order_items oi ON o.id = oi.order_id WHERE o.status = 'COMPLETED' AND o.order_date >= '2026-12-01' AND o.order_date < '2027-01-01'";
                json = """
                        {"action":"EXECUTE","sql":"%s","message":null}
                        """.formatted(sql);
            } else {
                throw new IllegalStateException("Unexpected benchmark question: " + question);
            }
            return new ChatResponse(List.of(new Generation(new AssistantMessage(json))));
        };
    }

    private static EmbeddingModel createStubEmbeddingModel() {
        return new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                throw new UnsupportedOperationException("Not needed in stub");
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
                if (text.contains("爆品") || text.contains("明星商品")) {
                    return new float[]{1.0f, 0.0f, 0.0f};
                }
                if (text.contains("客单价") || text.contains("每笔订单平均金额")) {
                    return new float[]{0.0f, 1.0f, 0.0f};
                }
                return new float[]{0.0f, 0.0f, 1.0f};
            }
        };
    }

    record EvalCase(
            String id,
            String question,
            String requiredEvidenceKeyword,
            SqlWorkflowStatus expectedStatus,
            Predicate<SqlWorkflowState> resultVerifier
    ) {
        boolean matchesEvidence(SqlWorkflowState state) {
            if (requiredEvidenceKeyword == null) {
                return true;
            }
            return state.getEvidence() != null && state.getEvidence().contains(requiredEvidenceKeyword);
        }
    }

    enum FailureCategory {
        WRONG_STATUS,
        MISSING_EVIDENCE,
        WRONG_RESULT
    }

    record EvalReport(
            String mode,
            int totalCases,
            int evidenceHitCount,
            int passedCount,
            int totalLlmCalls,
            int totalEvidenceChars,
            long elapsedMs,
            Map<FailureCategory, Integer> failureCounts
    ) {
        double accuracy() {
            return totalCases == 0 ? 0.0 : (double) passedCount / totalCases;
        }
    }
}
