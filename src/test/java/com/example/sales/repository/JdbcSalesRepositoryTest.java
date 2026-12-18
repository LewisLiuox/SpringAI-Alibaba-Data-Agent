package com.example.sales.repository;

import com.example.sales.entity.Order;
import com.example.sales.entity.ProductSales;
import com.example.sales.service.SalesCalculator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JdbcSalesRepositoryTest {

    private static final String JDBC_URL = H2SalesDatabase.memoryUrl("sales_test");
    private static final String USERNAME = "sa";
    private static final String PASSWORD = "";

    private static final LocalDate START_DATE = LocalDate.of(2026, 12, 1);
    private static final LocalDate END_DATE = LocalDate.of(2026, 12, 10);

    private JdbcSalesRepository repository;

    @BeforeEach
    void setUp() throws SQLException {
        H2SalesDatabase.resetSchema(JDBC_URL, USERNAME, PASSWORD);
        repository = new JdbcSalesRepository(new DriverManagerDataSource(JDBC_URL, USERNAME, PASSWORD));
    }

    @Test
    void matchesSalesCalculatorOnDefaultData() throws SQLException {
        H2SalesDatabase.seedDefaultData(JDBC_URL, USERNAME, PASSWORD);

        // 与 SalesCalculator.main 相同的一组订单，验证通过 SalesRepository 接口查询的结果与纯 Java 一致
        SalesRepository queryRepository = repository;
        List<Order> memoryOrders = List.of(
                new Order(1, "Apple", "COMPLETED", 2, new BigDecimal("5.50"), LocalDate.of(2026, 12, 1)),
                new Order(2, "Banana", "COMPLETED", 4, new BigDecimal("3.20"), LocalDate.of(2026, 12, 5)),
                new Order(3, "Apple", "COMPLETED", 3, new BigDecimal("5.50"), LocalDate.of(2026, 12, 9)),
                new Order(4, "Banana", "CANCELLED", 5, new BigDecimal("3.20"), LocalDate.of(2026, 12, 6)),
                new Order(5, "Orange", "COMPLETED", 1, new BigDecimal("6.00"), LocalDate.of(2026, 12, 10))
        );

        assertEquals(
                SalesCalculator.calculateCompletedSales(memoryOrders, START_DATE, END_DATE, "COUNT"),
                queryRepository.findCompletedSales(START_DATE, END_DATE, "COUNT")
        );
        assertEquals(
                SalesCalculator.calculateCompletedSales(memoryOrders, START_DATE, END_DATE, "AMOUNT"),
                queryRepository.findCompletedSales(START_DATE, END_DATE, "AMOUNT")
        );
    }

    @Test
    void sortsByCountDescendingThenGoodsNameAscending() throws SQLException {
        executeSql("""
                INSERT INTO products (id, goods_name, catalog_price) VALUES
                    (1, 'Banana', 3.20),
                    (2, 'Apple', 5.50),
                    (3, 'Orange', 3.00),
                    (4, 'Pear', 8.00);
                INSERT INTO orders (id, order_date, status) VALUES
                    (1, '2026-12-05', 'COMPLETED');
                INSERT INTO order_items (order_id, product_id, quantity, unit_price) VALUES
                    (1, 1, 5, 3.20),
                    (1, 2, 5, 5.50),
                    (1, 3, 8, 3.00),
                    (1, 4, 2, 8.00);
                """);

        assertEquals(
                List.of(
                        new ProductSales("Orange", 8, new BigDecimal("24.00")),
                        new ProductSales("Apple", 5, new BigDecimal("27.50")),
                        new ProductSales("Banana", 5, new BigDecimal("16.00")),
                        new ProductSales("Pear", 2, new BigDecimal("16.00"))
                ),
                repository.findCompletedSales(START_DATE, END_DATE, "COUNT")
        );
    }

    @Test
    void sortsByAmountDescendingThenGoodsNameAscending() throws SQLException {
        executeSql("""
                INSERT INTO products (id, goods_name, catalog_price) VALUES
                    (1, 'Pear', 8.00),
                    (2, 'Banana', 3.20),
                    (3, 'Apple', 5.50),
                    (4, 'Orange', 3.00);
                INSERT INTO orders (id, order_date, status) VALUES
                    (1, '2026-12-05', 'COMPLETED');
                INSERT INTO order_items (order_id, product_id, quantity, unit_price) VALUES
                    (1, 1, 2, 8.00),
                    (1, 2, 5, 3.20),
                    (1, 3, 5, 5.50),
                    (1, 4, 8, 3.00);
                """);

        assertEquals(
                List.of(
                        new ProductSales("Apple", 5, new BigDecimal("27.50")),
                        new ProductSales("Orange", 8, new BigDecimal("24.00")),
                        new ProductSales("Banana", 5, new BigDecimal("16.00")),
                        new ProductSales("Pear", 2, new BigDecimal("16.00"))
                ),
                repository.findCompletedSales(START_DATE, END_DATE, "AMOUNT")
        );
    }

    @Test
    void filtersByHalfOpenDateRangeAndHandlesEmptyResult() throws SQLException {
        executeSql("""
                INSERT INTO products (id, goods_name, catalog_price) VALUES
                    (1, 'Apple', 5.50),
                    (2, 'Banana', 3.20);
                INSERT INTO orders (id, order_date, status) VALUES
                    (1, '2026-11-30', 'COMPLETED'),
                    (2, '2026-12-01', 'COMPLETED'),
                    (3, '2026-12-10', 'COMPLETED'),
                    (4, '2026-12-11', 'COMPLETED');
                INSERT INTO order_items (order_id, product_id, quantity, unit_price) VALUES
                    (1, 1, 1, 5.50),
                    (2, 1, 2, 5.50),
                    (3, 1, 4, 5.50),
                    (4, 2, 3, 3.20);
                """);

        // 只有 2026-12-01（左闭）被统计，2026-12-10（右开）被排除
        assertEquals(
                List.of(new ProductSales("Apple", 2, new BigDecimal("11.00"))),
                repository.findCompletedSales(START_DATE, END_DATE, "COUNT")
        );
        // 起止日期相等或该时段无订单，应正常返回空列表
        assertEquals(List.of(), repository.findCompletedSales(START_DATE, START_DATE, "COUNT"));
        assertEquals(
                List.of(),
                repository.findCompletedSales(LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 25), "COUNT")
        );
    }

    @Test
    void rejectsInvalidArguments() {
        assertThrows(IllegalArgumentException.class,
                () -> repository.findCompletedSales(null, END_DATE, "COUNT"));
        assertThrows(IllegalArgumentException.class,
                () -> repository.findCompletedSales(START_DATE, null, "COUNT"));
        assertThrows(IllegalArgumentException.class,
                () -> repository.findCompletedSales(END_DATE, START_DATE, "COUNT"));
        assertThrows(IllegalArgumentException.class,
                () -> repository.findCompletedSales(START_DATE, END_DATE, null));
        assertThrows(IllegalArgumentException.class,
                () -> repository.findCompletedSales(START_DATE, END_DATE, "PRICE"));
    }

    @Test
    void createOrderCommitsBothOrderAndItemInTransaction() throws SQLException {
        H2SalesDatabase.seedDefaultData(JDBC_URL, USERNAME, PASSWORD);

        // 下单前：orders 5 条、order_items 5 条
        assertEquals(5, countRows("orders"));
        assertEquals(5, countRows("order_items"));

        // 新增一笔 Banana 订单（product_id=2, quantity=3, unitPrice=3.20）
        repository.createOrder(10, LocalDate.of(2026, 12, 8), "COMPLETED", 2, 3, new BigDecimal("3.20"));

        // 提交后：主表和明细表各增加 1 行，且汇总查询同步变成 Banana=7 (4+3)
        assertEquals(6, countRows("orders"));
        assertEquals(6, countRows("order_items"));
        assertEquals(
                List.of(
                        new ProductSales("Banana", 7, new BigDecimal("22.40")),
                        new ProductSales("Apple", 5, new BigDecimal("27.50"))
                ),
                repository.findCompletedSales(START_DATE, END_DATE, "COUNT")
        );
    }

    @Test
    void createOrderRollsBackOrderWhenOrderItemInsertFails() throws SQLException {
        H2SalesDatabase.seedDefaultData(JDBC_URL, USERNAME, PASSWORD);

        // product_id=999 不存在，插入 order_items 时会触发外键约束报错；
        // 即使 orders 主表已经执行过 INSERT，事务回滚后 orders 也必须保持原样（5 行）
        assertThrows(SQLException.class, () -> repository.createOrder(
                10, LocalDate.of(2026, 12, 8), "COMPLETED", 999, 2, new BigDecimal("5.50")));

        assertEquals(5, countRows("orders"));
        assertEquals(5, countRows("order_items"));
        assertEquals(
                List.of(
                        new ProductSales("Apple", 5, new BigDecimal("27.50")),
                        new ProductSales("Banana", 4, new BigDecimal("12.80"))
                ),
                repository.findCompletedSales(START_DATE, END_DATE, "COUNT")
        );
    }

    @Test
    void wrapsSqlExceptionWhenDatabaseTablesDoNotExist() {
        // 故意连一个没有建表的空 H2 库，复现“表不存在”故障，验证异常被包装且保留底层 SQLException 原因
        SalesRepository brokenRepository = new JdbcSalesRepository(
                new DriverManagerDataSource(H2SalesDatabase.memoryUrl("empty_uninitialized_db"), USERNAME, PASSWORD));

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> brokenRepository.findCompletedSales(START_DATE, END_DATE, "COUNT")
        );
        assertInstanceOf(SQLException.class, ex.getCause());
    }

    @Test
    void findsSalesByStatusForCompletedAndCancelled() throws SQLException {
        H2SalesDatabase.seedDefaultData(JDBC_URL, USERNAME, PASSWORD);

        // seedDefaultData 中只有第 4 号订单是 CANCELLED：Banana 5 件，单价 3.20，合计 16.00
        assertEquals(
                List.of(new ProductSales("Banana", 5, new BigDecimal("16.00"))),
                repository.findSalesByStatus("CANCELLED", START_DATE, END_DATE, "COUNT")
        );
        assertEquals(
                repository.findCompletedSales(START_DATE, END_DATE, "COUNT"),
                repository.findSalesByStatus("COMPLETED", START_DATE, END_DATE, "COUNT")
        );
    }

    @Test
    void rejectsInvalidStatusInFindSalesByStatus() {
        assertThrows(IllegalArgumentException.class,
                () -> repository.findSalesByStatus(null, START_DATE, END_DATE, "COUNT"));
        assertThrows(IllegalArgumentException.class,
                () -> repository.findSalesByStatus("   ", START_DATE, END_DATE, "COUNT"));
        assertThrows(IllegalArgumentException.class,
                () -> repository.findSalesByStatus("PENDING", START_DATE, END_DATE, "COUNT"));
    }

    private int countRows(String tableName) throws SQLException {
        try (Connection conn = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM " + tableName)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private void executeSql(String sql) throws SQLException {
        try (Connection conn = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement stmt = conn.createStatement()) {
            stmt.execute(sql);
        }
    }
}
