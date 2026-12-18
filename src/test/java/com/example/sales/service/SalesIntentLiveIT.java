package com.example.sales.service;

import com.example.sales.dto.IntentAction;
import com.example.sales.dto.SalesQueryIntent;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 阶段 4 真实模型集成实验（文件以 IT 结尾，默认 mvn test 不会误调付费 API；需手动 -Dtest=SalesIntentLiveIT test 触发）。
 */
@SpringBootTest
@ActiveProfiles("h2")
class SalesIntentLiveIT {

    @Autowired
    private SalesIntentExtractor extractor;

    @Value("${spring.ai.openai.api-key}")
    private String apiKey;

    @Test
    void extractsClearClarifyAndOutOfScopeIntents() {
        assertNotEquals("not-configured", apiKey,
                "Please create sales-practice/.env and set DEEPSEEK_API_KEY before running live test.");

        LocalDate today = LocalDate.of(2026, 12, 16);

        SalesQueryIntent clearQuery = extractor.extract("帮我查一下上个月已完成的商品销量", today);
        System.out.println("[Case 1 明确日期] " + clearQuery);
        assertEquals(IntentAction.QUERY, clearQuery.action());
        assertEquals("COMPLETED", clearQuery.status());
        assertEquals(LocalDate.of(2026, 11, 1), clearQuery.startDate());
        assertEquals(LocalDate.of(2026, 12, 1), clearQuery.endDate());
        assertEquals("COUNT", clearQuery.sortBy());

        SalesQueryIntent clarify = extractor.extract("帮我查一下销量", today);
        System.out.println("[Case 2 缺少日期] " + clarify);
        assertEquals(IntentAction.CLARIFY, clarify.action());
        assertNotNull(clarify.message());

        SalesQueryIntent outOfScope = extractor.extract("今天北京天气怎么样", today);
        System.out.println("[Case 3 超出业务范围] " + outOfScope);
        assertEquals(IntentAction.UNSUPPORTED, outOfScope.action());
        assertNotNull(outOfScope.message());
    }
}
