package com.example.sales.service;

import com.alibaba.druid.DbType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SqlSafetyValidator 纯单元测试：验证 Druid AST 能放行合法查询（且不误杀关键字字段/字符串），
 * 并拦截多语句注入、写操作、未替换占位符、加锁写表子句与越权表访问。
 */
class SqlSafetyValidatorTest {

    private static final List<String> ALLOWED_TABLES = List.of("products", "orders", "order_items");

    private final SqlSafetyValidator validator = new SqlSafetyValidator();

    @Test
    void allowsValidReadOnlySelectQueriesWithoutFalsePositives() {
        String joinTopProductSql = """
                SELECT p.goods_name, SUM(oi.quantity) AS total_count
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
        assertTrue(validator.findValidationError(joinTopProductSql, ALLOWED_TABLES).isEmpty());
        assertDoesNotThrow(() -> validator.validateOrThrow(joinTopProductSql, ALLOWED_TABLES));

        // 含疑似危险字符串常量（'DropBox' / '?'）以及大小写引号表名时，不应误杀
        String keywordLiteralSql = """
                SELECT p.goods_name, '?' AS marker
                FROM "PRODUCTS" p
                WHERE p.goods_name <> 'DropBox'
                LIMIT 10
                """;
        assertTrue(validator.findValidationError(keywordLiteralSql, ALLOWED_TABLES).isEmpty());

        // 合法 CTE 子查询别名也应正常放行
        String cteSql = """
                WITH completed_orders AS (
                    SELECT id, order_date FROM orders WHERE status = 'COMPLETED'
                )
                SELECT COUNT(*) FROM completed_orders
                """;
        assertTrue(validator.findValidationError(cteSql, ALLOWED_TABLES).isEmpty());
    }

    @Test
    void rejectsBlankAndInvalidSyntaxSql() {
        assertErrorContains("   ", "blank");
        assertErrorContains(null, "blank");
        assertErrorContains("SELECT FROM WHERE ???", "invalid syntax");
    }

    @Test
    void rejectsMultipleStatementsAndNonSelectStatements() {
        assertErrorContains("SELECT * FROM products; DROP TABLE orders;", "single SQL statement");
        assertErrorContains("DELETE FROM orders WHERE status = 'CANCELLED'", "read-only SELECT");
        assertErrorContains("UPDATE products SET catalog_price = 1.00", "read-only SELECT");
        assertErrorContains("INSERT INTO products (id, goods_name, catalog_price) VALUES (9, 'Pear', 2.00)",
                "read-only SELECT");
        assertErrorContains("DROP TABLE orders", "read-only SELECT");
        assertErrorContains("TRUNCATE TABLE orders", "read-only SELECT");
    }

    @Test
    void rejectsUnresolvedPlaceholdersAndLockOrIntoClauses() {
        assertErrorContains("SELECT * FROM orders WHERE status = ?", "unresolved '?'");
        assertErrorContains("SELECT * FROM orders FOR UPDATE", "FOR UPDATE");
    }

    @Test
    void rejectsUnauthorizedTablesInMainQuerySubqueryCteAndSystemSchema() {
        assertErrorContains("SELECT * FROM preset_query", "preset_query");
        assertErrorContains(
                "SELECT * FROM orders WHERE EXISTS (SELECT 1 FROM preset_query)",
                "preset_query");
        assertErrorContains(
                "WITH leak AS (SELECT * FROM preset_query) SELECT * FROM leak",
                "preset_query");
        assertErrorContains("SELECT * FROM information_schema.tables", "information_schema.tables");
    }

    @Test
    void rejectsMySqlLockingAndOutfileClausesAndAllowsBackticks() {
        String validMySqlJoin = """
                SELECT p.goods_name, SUM(oi.quantity) AS total_count
                FROM `orders` o
                JOIN `order_items` oi ON o.id = oi.order_id
                JOIN `products` p ON oi.product_id = p.id
                WHERE o.status = 'COMPLETED'
                GROUP BY p.id, p.goods_name
                LIMIT 10
                """;
        assertTrue(validator.findValidationError(validMySqlJoin, ALLOWED_TABLES, DbType.mysql).isEmpty());

        assertMySqlErrorContains("SELECT * FROM `orders` FOR UPDATE", "FOR UPDATE");
        assertMySqlErrorContains("SELECT * FROM `orders` FOR SHARE", "FOR SHARE");
        assertMySqlErrorContains("SELECT * FROM `orders` LOCK IN SHARE MODE", "LOCK IN SHARE MODE");
        assertMySqlErrorContains("SELECT * FROM `orders` INTO OUTFILE '/tmp/orders.csv'", "INTO");
        // Druid 1.2.22 在语法解析阶段即拒绝 MySQL INTO DUMPFILE 写法，同样会被安全拦截
        assertMySqlErrorContains("SELECT * FROM `orders` INTO DUMPFILE '/tmp/orders.bin'", "invalid syntax");
        assertMySqlErrorContains("SELECT * FROM mysql.user", "mysql.user");
    }

    @Test
    void validateOrThrowRejectsDangerousSqlAndEmptyAllowlist() {
        assertThrows(IllegalArgumentException.class,
                () -> validator.validateOrThrow("DELETE FROM orders", ALLOWED_TABLES));
        assertThrows(IllegalArgumentException.class,
                () -> validator.findValidationError("SELECT * FROM orders", List.of()));
    }

    private void assertMySqlErrorContains(String sql, String expectedFragment) {
        Optional<String> error = validator.findValidationError(sql, ALLOWED_TABLES, DbType.mysql);
        assertTrue(error.isPresent(), "Expected MySQL validation error for SQL: " + sql);
        assertTrue(error.get().contains(expectedFragment),
                "Expected error containing '" + expectedFragment + "', actual: " + error.get());
    }

    private void assertErrorContains(String sql, String expectedFragment) {
        Optional<String> error = validator.findValidationError(sql, ALLOWED_TABLES);
        assertTrue(error.isPresent(), "Expected validation error for SQL: " + sql);
        assertTrue(error.get().contains(expectedFragment),
                "Expected error containing '" + expectedFragment + "', actual: " + error.get());
    }
}
