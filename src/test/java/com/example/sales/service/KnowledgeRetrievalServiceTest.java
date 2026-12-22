package com.example.sales.service;

import com.example.sales.dto.KnowledgeEntry;
import com.example.sales.dto.RetrievedKnowledge;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.web.client.ResourceAccessException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * KnowledgeRetrievalService 离线单元测试：
 * 用确定性的 3 维向量桩模型验证语义排序、Top-K 截断、active/relatedTables 过滤、阈值过滤与异常优雅降级。
 */
class KnowledgeRetrievalServiceTest {

    private static final List<String> SALES_TABLES = List.of("products", "orders", "order_items");

    @Test
    void ranksMatchingEntriesDescendingAndLimitsToTopK() {
        KnowledgeRetrievalService service = createStubService(Map.of(
                "GMV 口径", new float[]{1.0f, 0.0f, 0.0f},
                "日期口径", new float[]{0.8f, 0.6f, 0.0f},
                "退单口径", new float[]{0.1f, 0.99f, 0.0f},
                "查有效营收", new float[]{1.0f, 0.1f, 0.0f}
        ), List.of(
                new KnowledgeEntry("gmv", "GMV 口径", "有效营收按 COMPLETED 计算", List.of("orders", "order_items"), true),
                new KnowledgeEntry("date", "日期口径", "左闭右开日期窗口", List.of("orders"), true),
                new KnowledgeEntry("cancel", "退单口径", "CANCELLED 为取消订单", List.of("orders"), true)
        ));

        List<RetrievedKnowledge> hits = service.search("查有效营收", SALES_TABLES, 2, 0.5);

        assertEquals(2, hits.size());
        assertEquals("gmv", hits.get(0).entry().id());
        assertEquals("date", hits.get(1).entry().id());
        assertTrue(hits.get(0).score() > hits.get(1).score());
    }

    @Test
    void filtersOutInactiveAndOutOfScopeTableEntries() {
        KnowledgeRetrievalService service = createStubService(Map.of(
                "已停用草稿", new float[]{1.0f, 0.0f, 0.0f},
                "越权表规则", new float[]{1.0f, 0.0f, 0.0f},
                "有效规则", new float[]{0.7f, 0.7f, 0.0f},
                "营收问题", new float[]{1.0f, 0.0f, 0.0f}
        ), List.of(
                new KnowledgeEntry("draft", "已停用草稿", "8折补贴", List.of("orders"), false),
                new KnowledgeEntry("hr", "越权表规则", "考勤天数", List.of("employee_attendance"), true),
                new KnowledgeEntry("valid", "有效规则", "已完成订单", List.of("orders"), true)
        ));

        List<RetrievedKnowledge> hits = service.search("营收问题", SALES_TABLES, 5, 0.5);

        assertEquals(1, hits.size());
        assertEquals("valid", hits.get(0).entry().id());
    }

    @Test
    void returnsEmptyListAndFallsBackToDefaultEvidenceWhenBelowThreshold() {
        KnowledgeRetrievalService service = createStubService(Map.of(
                "GMV 口径", new float[]{1.0f, 0.0f, 0.0f},
                "无关问题", new float[]{0.0f, 1.0f, 0.0f}
        ), List.of(
                new KnowledgeEntry("gmv", "GMV 口径", "有效营收", List.of("orders"), true)
        ));

        List<RetrievedKnowledge> hits = service.search("无关问题", SALES_TABLES, 3, 0.5);
        String evidence = service.retrieveEvidence("无关问题", SALES_TABLES);

        assertTrue(hits.isEmpty());
        assertEquals(KnowledgeRetrievalService.DEFAULT_EVIDENCE, evidence);
    }

    @Test
    void fallsBackToDefaultEvidenceWhenEmbeddingModelFails() {
        EmbeddingModel failingModel = new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                throw new ResourceAccessException("Embedding endpoint timed out");
            }

            @Override
            public float[] embed(Document document) {
                throw new ResourceAccessException("Embedding endpoint timed out");
            }

            @Override
            public List<float[]> embed(List<String> texts) {
                throw new ResourceAccessException("Embedding endpoint timed out");
            }
        };
        KnowledgeRetrievalService service = new KnowledgeRetrievalService(
                failingModel, KnowledgeRetrievalService.defaultEntries());

        String evidence = service.retrieveEvidence("查一下有效营收", SALES_TABLES);

        assertEquals(KnowledgeRetrievalService.DEFAULT_EVIDENCE, evidence);
        assertFalse(evidence.isBlank());
    }

    private static KnowledgeRetrievalService createStubService(
            Map<String, float[]> keywordVectors,
            List<KnowledgeEntry> entries) {
        EmbeddingModel stubModel = new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                throw new UnsupportedOperationException("Not needed in stub");
            }

            @Override
            public float[] embed(Document document) {
                return matchVector(document.getText());
            }

            @Override
            public float[] embed(String text) {
                return matchVector(text);
            }

            @Override
            public List<float[]> embed(List<String> texts) {
                return texts.stream().map(this::matchVector).toList();
            }

            private float[] matchVector(String text) {
                for (Map.Entry<String, float[]> e : keywordVectors.entrySet()) {
                    if (text.contains(e.getKey())) {
                        return e.getValue();
                    }
                }
                return new float[]{0.0f, 0.0f, 1.0f};
            }
        };
        return new KnowledgeRetrievalService(stubModel, entries);
    }
}
