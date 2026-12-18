package com.example.sales.service;

import com.example.sales.dto.SqlQueryResult;
import com.example.sales.entity.PresetQuery;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ReadOnlySqlExecutor 集成测试：验证受保护执行、动态列别名提取、0 行空结果，
 * 以及归还 Hikari 连接池时恢复 readOnly 状态不误伤后续写操作。
 */
@SpringBootTest
@ActiveProfiles("h2")
class ReadOnlySqlExecutorTest {

    private static final List<String> ALLOWED_TABLES = List.of("products", "orders", "order_items");

    @Autowired
    private ReadOnlySqlExecutor executor;

    @Autowired
    private PresetQueryService presetQueryService;

    @Test
    void executesValidatedSelectAndPreservesAliasOrderAndNumericTypes() {
        String sql = """
                SELECT p.goods_name,
                       SUM(oi.quantity) AS total_count
                FROM orders o
                JOIN order_items oi ON o.id = oi.order_id
                JOIN products p ON oi.product_id = p.id
                WHERE o.status = 'COMPLETED'
                  AND o.order_date >= '2026-12-01'
                  AND o.order_date < '2027-01-01'
                GROUP BY p.id, p.goods_name
                ORDER BY total_count DESC, p.goods_name ASC
                LIMIT 1
                """;

        SqlQueryResult result = executor.execute(sql, ALLOWED_TABLES);

        assertEquals(List.of("goods_name", "total_count"), result.columns());
        assertEquals(1, result.rows().size());
        assertEquals("Apple", result.rows().get(0).get("goods_name"));
        assertEquals(5L, ((Number) result.rows().get(0).get("total_count")).longValue());
    }

    @Test
    void returnsColumnsAndEmptyRowsWhenNoRecordsMatch() {
        String sql = """
                SELECT p.goods_name, SUM(oi.quantity) AS total_count
                FROM orders o
                JOIN order_items oi ON o.id = oi.order_id
                JOIN products p ON oi.product_id = p.id
                WHERE o.order_date >= '2099-01-01'
                GROUP BY p.id, p.goods_name
                """;

        SqlQueryResult result = executor.execute(sql, ALLOWED_TABLES);

        assertEquals(List.of("goods_name", "total_count"), result.columns());
        assertTrue(result.rows().isEmpty());
    }

    @Test
    void blocksUnsafeSqlAndDoesNotPoisonConnectionPoolForSubsequentWrites() {
        assertThrows(IllegalArgumentException.class,
                () -> executor.execute("DELETE FROM orders", ALLOWED_TABLES));
        assertThrows(IllegalArgumentException.class,
                () -> executor.execute("SELECT * FROM preset_query", ALLOWED_TABLES));

        // 先执行一次只读查询，再验证同一应用下写业务依然正常（说明 Hikari 连接归还后未残留 readOnly=true）
        executor.execute("SELECT COUNT(*) AS cnt FROM orders", ALLOWED_TABLES);
        PresetQuery input = new PresetQuery();
        input.setTitle("Pool Health Check");
        input.setDefaultStatus("COMPLETED");
        input.setDefaultSortBy("COUNT");
        input.setSortOrder(99);
        input.setIsActive(true);
        PresetQuery created = presetQueryService.create(input);
        presetQueryService.delete(created.getId());
    }
}
