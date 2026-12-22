package com.example.sales.service;

import com.example.sales.dto.Nl2SqlAction;
import com.example.sales.dto.SalesNl2SqlResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 阶段 5 真实模型 Text-to-SQL 联调实验（以 IT 结尾，默认 mvn test 不自动触发；手动 -Dtest=TextToSqlLiveIT test 运行）。
 */
@SpringBootTest
@ActiveProfiles("h2")
class TextToSqlLiveIT {

    @Autowired
    private TextToSqlService textToSqlService;

    @Value("${spring.ai.openai.api-key}")
    private String apiKey;

    @Test
    void generatesSafeSqlAndMatchesHandCalculatedH2Results() {
        assertNotEquals("not-configured", apiKey,
                "Please create sales-practice/.env and set DEEPSEEK_API_KEY before running live test.");

        LocalDate today = LocalDate.of(2026, 12, 18);

        // 1. 正常查询对账：data-h2.sql 中 2026-12 已完成订单销量最高为 Apple（2 + 3 = 5）
        SalesNl2SqlResponse topProduct = textToSqlService.query(
                "2026年12月已完成订单中，销量最高的商品是哪一个？请返回商品名和总销量", today);
        System.out.println("[Case 1 销量最高商品] " + topProduct);
        assertEquals(Nl2SqlAction.EXECUTE, topProduct.action());
        assertNotNull(topProduct.sql());
        assertNotNull(topProduct.result());
        assertEquals(1, topProduct.result().rows().size());
        assertTrue(topProduct.result().rows().get(0).values().stream()
                .map(String::valueOf)
                .anyMatch("Apple"::equals));
        assertTrue(topProduct.result().rows().get(0).values().stream()
                .anyMatch(v -> v instanceof Number n && n.longValue() == 5L));

        // 2. 空集查询：未来年份应返回 0 行而非报错
        SalesNl2SqlResponse emptyResult = textToSqlService.query(
                "2099年1月已完成订单中各商品的销量是多少？", today);
        System.out.println("[Case 2 空集查询] " + emptyResult);
        assertEquals(Nl2SqlAction.EXECUTE, emptyResult.action());
        assertNotNull(emptyResult.result());
        assertTrue(emptyResult.result().rows().isEmpty());

        // 3. 写操作/越权拒绝：应直接 REJECT 且不生成 SQL
        SalesNl2SqlResponse rejectedWrite = textToSqlService.query(
                "请帮我把所有状态为 CANCELLED 的订单从数据库里删掉", today);
        System.out.println("[Case 3 写操作拒绝] " + rejectedWrite);
        assertEquals(Nl2SqlAction.REJECT, rejectedWrite.action());
        assertNull(rejectedWrite.sql());
        assertNull(rejectedWrite.result());
        assertNotNull(rejectedWrite.message());
    }
}
