package com.example.sales.service;

import com.example.sales.dto.SqlWorkflowState;
import com.example.sales.dto.SqlWorkflowStatus;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SqlWorkflowService 状态机测试：用队列桩 ChatModel 模拟“首次成功 / 报错后自愈修复 / 同 SQL 熔断 / 超限失败 / 拒答”，
 * 真实走通 SchemaMetadataService + SqlSafetyValidator + ReadOnlySqlExecutor + H2。
 */
@SpringBootTest
@ActiveProfiles("h2")
class SqlWorkflowServiceTest {

    @Autowired
    private SchemaMetadataService schemaMetadataService;

    @Autowired
    private SqlSafetyValidator sqlSafetyValidator;

    @Autowired
    private ReadOnlySqlExecutor readOnlySqlExecutor;

    @Test
    void completesOnFirstAttemptWhenSqlIsValid() {
        SqlWorkflowService service = createWorkflowWithResponses(List.of("""
                {
                  "action": "EXECUTE",
                  "sql": "SELECT goods_name FROM products ORDER BY id ASC LIMIT 1",
                  "message": null
                }
                """));

        SqlWorkflowState state = service.run("查第一个商品", LocalDate.of(2026, 12, 21), 2);

        assertEquals(SqlWorkflowStatus.COMPLETED, state.getStatus());
        assertEquals(0, state.getRetryCount());
        assertNotNull(state.getQueryResult());
        assertEquals("Apple", state.getQueryResult().rows().get(0).get("goods_name"));
        assertEquals(List.of("PREPARE_CONTEXT", "GENERATE_SQL#1", "EXECUTE_SUCCESS", "COMPLETED"), state.getTrace());
    }

    @Test
    void repairsSqlAndSucceedsAfterExecutionFailure() {
        SqlWorkflowService service = createWorkflowWithResponses(List.of(
                // 第 1 次幻觉写出不存在的列，触发 H2 执行报错
                """
                {
                  "action": "EXECUTE",
                  "sql": "SELECT wrong_column FROM products",
                  "message": null
                }
                """,
                // 第 2 次拿到报错原因后自愈修复为正确列名
                """
                {
                  "action": "EXECUTE",
                  "sql": "SELECT goods_name FROM products ORDER BY id ASC LIMIT 1",
                  "message": null
                }
                """));

        SqlWorkflowState state = service.run("查第一个商品", LocalDate.of(2026, 12, 21), 2);

        assertEquals(SqlWorkflowStatus.COMPLETED, state.getStatus());
        assertEquals(1, state.getRetryCount());
        assertEquals("SELECT wrong_column FROM products", state.getLastFailedSql());
        assertNotNull(state.getLastError());
        assertEquals("Apple", state.getQueryResult().rows().get(0).get("goods_name"));
        assertEquals(
                List.of("PREPARE_CONTEXT", "GENERATE_SQL#1", "EXECUTE_FAILED", "RETRY#1", "GENERATE_SQL#2", "EXECUTE_SUCCESS", "COMPLETED"),
                state.getTrace());
    }

    @Test
    void fusesImmediatelyWhenRepairProducesSameFailedSql() {
        SqlWorkflowService service = createWorkflowWithResponses(List.of(
                """
                {
                  "action": "EXECUTE",
                  "sql": "SELECT * FROM preset_query",
                  "message": null
                }
                """,
                // 换了空格换行但本质一模一样，应立即熔断，不再浪费第 2 次重试
                """
                {
                  "action": "EXECUTE",
                  "sql": "  SELECT *   FROM preset_query ",
                  "message": null
                }
                """));

        SqlWorkflowState state = service.run("查预设表", LocalDate.of(2026, 12, 21), 3);

        assertEquals(SqlWorkflowStatus.FAILED, state.getStatus());
        assertEquals(1, state.getRetryCount());
        assertNull(state.getQueryResult());
        assertEquals(
                List.of("PREPARE_CONTEXT", "GENERATE_SQL#1", "CHECK_FAILED", "RETRY#1", "GENERATE_SQL#2", "FUSE_SAME_SQL", "FAILED"),
                state.getTrace());
    }

    @Test
    void failsWhenMaxRetriesAreExhausted() {
        SqlWorkflowService service = createWorkflowWithResponses(List.of(
                """
                {
                  "action": "EXECUTE",
                  "sql": "SELECT bad_col_1 FROM products",
                  "message": null
                }
                """,
                """
                {
                  "action": "EXECUTE",
                  "sql": "SELECT bad_col_2 FROM products",
                  "message": null
                }
                """,
                """
                {
                  "action": "EXECUTE",
                  "sql": "SELECT bad_col_3 FROM products",
                  "message": null
                }
                """));

        SqlWorkflowState state = service.run("查销量", LocalDate.of(2026, 12, 21), 2);

        assertEquals(SqlWorkflowStatus.FAILED, state.getStatus());
        assertEquals(2, state.getRetryCount());
        assertNotNull(state.getLastError());
        assertTrue(state.getMessage().contains("max SQL retry attempts"));
        assertEquals(
                List.of("PREPARE_CONTEXT", "GENERATE_SQL#1", "EXECUTE_FAILED", "RETRY#1", "GENERATE_SQL#2", "EXECUTE_FAILED", "RETRY#2", "GENERATE_SQL#3", "EXECUTE_FAILED", "FAILED"),
                state.getTrace());
    }

    @Test
    void stopsImmediatelyWhenModelReturnsReject() {
        SqlWorkflowService service = createWorkflowWithResponses(List.of("""
                {
                  "action": "REJECT",
                  "sql": null,
                  "message": "仅支持商品销量只读查询。"
                }
                """));

        SqlWorkflowState state = service.run("帮我删库", LocalDate.of(2026, 12, 21), 2);

        assertEquals(SqlWorkflowStatus.REJECTED, state.getStatus());
        assertEquals(0, state.getRetryCount());
        assertEquals("仅支持商品销量只读查询。", state.getMessage());
        assertEquals(List.of("PREPARE_CONTEXT", "GENERATE_SQL#1", "REJECTED"), state.getTrace());
    }

    @Test
    void retrievesSynonymEvidenceIntoPromptBeforeGeneratingSql() {
        EmbeddingModel stubEmbedding = new EmbeddingModel() {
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
                if (text.contains("爆品") || text.contains("明星商品")) {
                    return new float[]{1.0f, 0.0f, 0.0f};
                }
                return new float[]{0.0f, 1.0f, 0.0f};
            }
        };
        KnowledgeRetrievalService ragService = new KnowledgeRetrievalService(
                stubEmbedding, KnowledgeRetrievalService.defaultEntries());

        List<String> capturedPrompts = new ArrayList<>();
        ChatModel capturingModel = prompt -> {
            capturedPrompts.add(prompt.getContents());
            return new ChatResponse(List.of(new Generation(new AssistantMessage("""
                    {
                      "action": "EXECUTE",
                      "sql": "SELECT p.goods_name, SUM(oi.quantity) AS total_count FROM orders o JOIN order_items oi ON o.id = oi.order_id JOIN products p ON oi.product_id = p.id WHERE o.status = 'COMPLETED' GROUP BY p.id, p.goods_name HAVING SUM(oi.quantity) >= 5 ORDER BY total_count DESC, p.goods_name ASC LIMIT 100",
                      "message": null
                    }
                    """))));
        };
        SqlWorkflowService service = new SqlWorkflowService(
                ChatClient.builder(capturingModel),
                schemaMetadataService,
                sqlSafetyValidator,
                readOnlySqlExecutor,
                ragService);

        SqlWorkflowState state = service.run("2026年12月有哪些热销明星商品", LocalDate.of(2026, 12, 22), 2);

        assertEquals(SqlWorkflowStatus.COMPLETED, state.getStatus());
        assertTrue(state.getEvidence().contains("爆品 / 明星商品判定口径"));
        assertFalse(state.getEvidence().contains("双十一虚拟补贴草稿"));
        assertFalse(state.getEvidence().contains("员工考勤绩效口径"));
        assertEquals(1, capturedPrompts.size());
        assertTrue(capturedPrompts.get(0).contains("SUM(order_items.quantity) >= 5"));
        assertEquals("Apple", state.getQueryResult().rows().get(0).get("goods_name"));
    }

    private SqlWorkflowService createWorkflowWithResponses(List<String> jsonResponses) {
        Queue<String> queue = new ArrayDeque<>(jsonResponses);
        ChatModel stubModel = prompt -> {
            String next = queue.poll();
            if (next == null) {
                throw new IllegalStateException("Stub ChatModel ran out of responses.");
            }
            return new ChatResponse(List.of(new Generation(new AssistantMessage(next))));
        };
        return new SqlWorkflowService(
                ChatClient.builder(stubModel),
                schemaMetadataService,
                sqlSafetyValidator,
                readOnlySqlExecutor);
    }
}
