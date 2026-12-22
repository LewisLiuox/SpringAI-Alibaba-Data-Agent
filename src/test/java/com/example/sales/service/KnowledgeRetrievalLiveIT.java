package com.example.sales.service;

import com.example.sales.dto.RetrievedKnowledge;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 阶段 6 第 3 节真实向量检索集成实验（调用硅基流动 BAAI/bge-m3，默认 mvn test 不自动触发）：
 * 运行前请先在 sales-practice/.env 中加入 SILICONFLOW_API_KEY，然后执行：
 * mvn -f sales-practice/pom.xml -o -Dtest=KnowledgeRetrievalLiveIT test
 */
@SpringBootTest
@ActiveProfiles("h2")
class KnowledgeRetrievalLiveIT {

    private static final List<String> SALES_TABLES = List.of("products", "orders", "order_items");

    @Autowired
    private KnowledgeRetrievalService knowledgeRetrievalService;

    @Value("${spring.ai.openai.embedding.api-key}")
    private String embeddingApiKey;

    @Test
    void recallsSynonymBusinessRulesWithSiliconFlowBgeM3() {
        assertNotEquals("not-configured", embeddingApiKey,
                "Please set SILICONFLOW_API_KEY in sales-practice/.env before running KnowledgeRetrievalLiveIT.");

        // 实验 1：问法用“热销明星商品”，测试能否跨字面同义召回“爆品”规则，且绝不召回草稿/考勤规则
        String hotQuery = "上个月热销明星商品有哪些";
        List<RetrievedKnowledge> hotHits = knowledgeRetrievalService.search(hotQuery, SALES_TABLES, 3, 0.35);
        System.out.println("=== Query 1: " + hotQuery + " ===");
        for (RetrievedKnowledge hit : hotHits) {
            System.out.printf("  score=%.4f | id=%s | title=%s%n",
                    hit.score(), hit.entry().id(), hit.entry().title());
        }
        assertFalse(hotHits.isEmpty());
        assertTrue(hotHits.stream().anyMatch(h -> "hot_product".equals(h.entry().id())));
        assertTrue(hotHits.stream().noneMatch(h -> "draft_promo_rule".equals(h.entry().id())));
        assertTrue(hotHits.stream().noneMatch(h -> "hr_attendance_rule".equals(h.entry().id())));

        // 实验 2：问法用“每笔订单平均金额和有效营收”，测试能否召回“客单价”和“GMV”规则
        String revenueQuery = "帮我算一下每笔订单平均金额和有效营收";
        List<RetrievedKnowledge> revenueHits = knowledgeRetrievalService.search(revenueQuery, SALES_TABLES, 3, 0.35);
        System.out.println("=== Query 2: " + revenueQuery + " ===");
        for (RetrievedKnowledge hit : revenueHits) {
            System.out.printf("  score=%.4f | id=%s | title=%s%n",
                    hit.score(), hit.entry().id(), hit.entry().title());
        }
        assertFalse(revenueHits.isEmpty());
        assertTrue(revenueHits.stream().anyMatch(h -> "order_aov".equals(h.entry().id())));
        assertTrue(revenueHits.stream().anyMatch(h -> "gmv_revenue".equals(h.entry().id())));
    }
}
