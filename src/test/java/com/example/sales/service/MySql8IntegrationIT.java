package com.example.sales.service;

import com.example.sales.dto.SqlQueryResult;
import com.example.sales.dto.TableMetadata;
import com.example.sales.entity.PresetQuery;
import com.example.sales.entity.ProductSales;
import com.example.sales.repository.SalesRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实 MySQL 8 集成验证（显式指定 -Dtest=MySql8IntegrationIT 运行，依赖本机 MYSQL80、sales_practice 库与 .env 配置）：
 * 验证 JDBC 汇总对账、MyBatis CRUD 与 InnoDB 事务回滚、Schema 元数据反引号方言、只读执行器及 EXPLAIN 执行计划。
 */
@SpringBootTest
@ActiveProfiles("mysql")
class MySql8IntegrationIT {

    private static final List<String> ALLOWED_TABLES = List.of("products", "orders", "order_items");

    @Autowired
    private DataSource dataSource;

    @Autowired
    private SalesRepository salesRepository;

    @Autowired
    private PresetQueryService presetQueryService;

    @Autowired
    private SchemaMetadataService schemaMetadataService;

    @Autowired
    private ReadOnlySqlExecutor readOnlySqlExecutor;

    @Test
    void verifiesSalesReconciliationWithH2Baseline() {
        LocalDate start = LocalDate.of(2026, 12, 1);
        LocalDate end = LocalDate.of(2026, 12, 10);

        List<ProductSales> completedByCount = salesRepository.findCompletedSales(start, end, "COUNT");
        assertEquals(2, completedByCount.size());
        assertEquals("Apple", completedByCount.get(0).getGoodsName());
        assertEquals(5, completedByCount.get(0).getTotalCount());
        assertEquals(0, new BigDecimal("27.50").compareTo(completedByCount.get(0).getTotalAmount()));
        assertEquals("Banana", completedByCount.get(1).getGoodsName());
        assertEquals(4, completedByCount.get(1).getTotalCount());
        assertEquals(0, new BigDecimal("12.80").compareTo(completedByCount.get(1).getTotalAmount()));

        List<ProductSales> cancelled = salesRepository.findSalesByStatus("CANCELLED", start, end, "AMOUNT");
        assertEquals(1, cancelled.size());
        assertEquals("Banana", cancelled.get(0).getGoodsName());
        assertEquals(5, cancelled.get(0).getTotalCount());
        assertEquals(0, new BigDecimal("16.00").compareTo(cancelled.get(0).getTotalAmount()));

        assertTrue(salesRepository.findCompletedSales(LocalDate.of(2099, 1, 1), LocalDate.of(2099, 1, 31), "COUNT").isEmpty());
    }

    @Test
    void verifiesMyBatisCrudAndInnoDbTransactionRollback() {
        List<PresetQuery> before = presetQueryService.list(false, 1, 20);
        assertEquals(2, before.size(), "Expected 2 seeded preset_query rows from data-mysql.sql");

        PresetQuery draft = new PresetQuery();
        draft.setTitle("Temp MySQL Check");
        draft.setDefaultStatus("COMPLETED");
        draft.setDefaultSortBy("AMOUNT");
        draft.setSortOrder(99);
        draft.setIsActive(true);

        PresetQuery created = presetQueryService.create(draft);
        try {
            PresetQuery loaded = presetQueryService.getById(created.getId());
            assertEquals("Temp MySQL Check", loaded.getTitle());

            PresetQuery patch = new PresetQuery();
            patch.setTitle("Temp MySQL Updated");
            PresetQuery updated = presetQueryService.update(created.getId(), patch);
            assertEquals("Temp MySQL Updated", updated.getTitle());
        } finally {
            presetQueryService.delete(created.getId());
        }

        // 验证 @Transactional 批量重置在第 2 条非法时整笔回滚，原有 2 条预设完好无损
        PresetQuery validItem = new PresetQuery();
        validItem.setTitle("Should Rollback");
        validItem.setDefaultStatus("COMPLETED");
        validItem.setDefaultSortBy("COUNT");
        validItem.setSortOrder(1);

        PresetQuery invalidItem = new PresetQuery();
        invalidItem.setTitle("Bad Status");
        invalidItem.setDefaultStatus("UNKNOWN");
        invalidItem.setDefaultSortBy("COUNT");
        invalidItem.setSortOrder(2);

        assertThrows(IllegalArgumentException.class,
                () -> presetQueryService.replaceAll(List.of(validItem, invalidItem)));

        List<PresetQuery> after = presetQueryService.list(false, 1, 20);
        assertEquals(2, after.size());
        assertEquals(before.get(0).getTitle(), after.get(0).getTitle());
        assertEquals(before.get(1).getTitle(), after.get(1).getTitle());
    }

    @Test
    void verifiesSchemaMetadataBacktickDialectAndReadOnlyExecutor() throws Exception {
        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            System.out.println(">>> MySQL Product: " + meta.getDatabaseProductName() + " " + meta.getDatabaseProductVersion());
            System.out.println(">>> Identifier Quote: [" + meta.getIdentifierQuoteString() + "]");
            assertEquals("`", meta.getIdentifierQuoteString());

            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery("SELECT @@sql_mode")) {
                if (rs.next()) {
                    System.out.println(">>> sql_mode: " + rs.getString(1));
                }
            }
        }

        List<TableMetadata> tables = schemaMetadataService.loadAllowedTables(ALLOWED_TABLES);
        assertEquals(3, tables.size());
        String promptSchema = schemaMetadataService.formatPromptSchema(tables);
        System.out.println(">>> MySQL Prompt Schema:\n" + promptSchema);
        assertTrue(promptSchema.contains("Table: orders"));
        assertTrue(promptSchema.contains("COMPLETED"));
        assertFalse(promptSchema.contains("preset_query"));

        String sql = """
                SELECT p.goods_name AS goods_name,
                       SUM(oi.quantity) AS total_quantity
                FROM `orders` o
                JOIN `order_items` oi ON o.id = oi.order_id
                JOIN `products` p ON oi.product_id = p.id
                WHERE o.status = 'COMPLETED'
                  AND o.order_date >= '2026-12-01'
                  AND o.order_date < '2026-12-10'
                GROUP BY p.id, p.goods_name
                ORDER BY total_quantity DESC, p.goods_name ASC
                LIMIT 1
                """;
        SqlQueryResult result = readOnlySqlExecutor.execute(sql, ALLOWED_TABLES);
        assertEquals(List.of("goods_name", "total_quantity"), result.columns());
        assertEquals(1, result.rows().size());
        assertEquals("Apple", result.rows().get(0).get("goods_name"));
        assertEquals(0, new BigDecimal("5").compareTo(new BigDecimal(result.rows().get(0).get("total_quantity").toString())));

        // 确认连接归还连接池后 readOnly 状态已还原为 false
        try (Connection conn = dataSource.getConnection()) {
            assertFalse(conn.isReadOnly(), "Connection readOnly state must be restored after ReadOnlySqlExecutor");
        }

        // 确认真实 MySQL 方言下已精准拦截加锁与导出文件子句（同时核对拒绝消息，避免误放行其它异常）
        IllegalArgumentException forShareEx = assertThrows(IllegalArgumentException.class,
                () -> readOnlySqlExecutor.execute("SELECT * FROM `orders` FOR SHARE", ALLOWED_TABLES));
        assertTrue(forShareEx.getMessage().contains("FOR SHARE"), forShareEx.getMessage());

        IllegalArgumentException lockInShareEx = assertThrows(IllegalArgumentException.class,
                () -> readOnlySqlExecutor.execute("SELECT * FROM `orders` LOCK IN SHARE MODE", ALLOWED_TABLES));
        assertTrue(lockInShareEx.getMessage().contains("LOCK IN SHARE MODE"), lockInShareEx.getMessage());

        IllegalArgumentException outfileEx = assertThrows(IllegalArgumentException.class,
                () -> readOnlySqlExecutor.execute("SELECT * FROM `orders` INTO OUTFILE '/tmp/dump.csv'", ALLOWED_TABLES));
        assertTrue(outfileEx.getMessage().contains("INTO"), outfileEx.getMessage());
    }

    @Test
    void printsExplainWithAndWithoutCompositeIndex() throws Exception {
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            System.out.println(">>> SHOW INDEX FROM orders:");
            try (ResultSet rs = stmt.executeQuery("SHOW INDEX FROM orders")) {
                while (rs.next()) {
                    System.out.printf("    key=%s, seq=%d, col=%s, type=%s%n",
                            rs.getString("Key_name"),
                            rs.getInt("Seq_in_index"),
                            rs.getString("Column_name"),
                            rs.getString("Index_type"));
                }
            }

            printExplain(stmt, "WITH idx_orders_status_date",
                    "EXPLAIN SELECT id, order_date, status FROM orders "
                            + "WHERE status = 'COMPLETED' AND order_date >= '2026-12-01' AND order_date < '2026-12-10'");
            printExplain(stmt, "FORCE INDEX (idx_orders_status_date)",
                    "EXPLAIN SELECT id, order_date, status FROM orders FORCE INDEX (idx_orders_status_date) "
                            + "WHERE status = 'COMPLETED' AND order_date >= '2026-12-01' AND order_date < '2026-12-10'");
            printExplain(stmt, "ONLY order_date (violates leftmost prefix)",
                    "EXPLAIN SELECT id, order_date, status FROM orders FORCE INDEX (idx_orders_status_date) "
                            + "WHERE order_date = '2026-12-05'");
            printExplain(stmt, "ONLY order_date (auto optimizer)",
                    "EXPLAIN SELECT id, order_date, status FROM orders "
                            + "WHERE order_date = '2026-12-05'");
        }
    }

    private static void printExplain(Statement stmt, String label, String explainSql) throws Exception {
        System.out.println(">>> EXPLAIN [" + label + "]:");
        try (ResultSet rs = stmt.executeQuery(explainSql)) {
            while (rs.next()) {
                System.out.printf("    table=%s, type=%s, possible_keys=%s, key=%s, key_len=%s, rows=%s, Extra=%s%n",
                        rs.getString("table"),
                        rs.getString("type"),
                        rs.getString("possible_keys"),
                        rs.getString("key"),
                        rs.getString("key_len"),
                        rs.getString("rows"),
                        rs.getString("Extra"));
            }
        }
    }
}
