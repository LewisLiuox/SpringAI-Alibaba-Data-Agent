package com.example.sales.repository;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * H2 内存库辅助类：负责创建表结构和写入测试数据，避免把建表脚本堆进查询仓库里。
 */
public final class H2SalesDatabase {

    private H2SalesDatabase() {
    }

    /**
     * 拼出 H2 内存库连接串；DB_CLOSE_DELAY=-1 保证连接关闭后内存库不会被立刻清空。
     */
    public static String memoryUrl(String dbName) {
        return "jdbc:h2:mem:" + dbName + ";DB_CLOSE_DELAY=-1";
    }

    /**
     * 重建三张业务表（products / orders / order_items）。
     */
    public static void resetSchema(String jdbcUrl, String username, String password) throws SQLException {
        try (Connection conn = DriverManager.getConnection(jdbcUrl, username, password);
             Statement stmt = conn.createStatement()) {
            stmt.execute("DROP TABLE IF EXISTS order_items");
            stmt.execute("DROP TABLE IF EXISTS orders");
            stmt.execute("DROP TABLE IF EXISTS products");

            stmt.execute("""
                    CREATE TABLE products (
                        id INT PRIMARY KEY,
                        goods_name VARCHAR(100) NOT NULL,
                        catalog_price DECIMAL(10, 2) NOT NULL
                    )
                    """);

            stmt.execute("""
                    CREATE TABLE orders (
                        id INT PRIMARY KEY,
                        order_date DATE NOT NULL,
                        status VARCHAR(20) NOT NULL
                    )
                    """);

            stmt.execute("""
                    CREATE TABLE order_items (
                        id INT AUTO_INCREMENT PRIMARY KEY,
                        order_id INT NOT NULL,
                        product_id INT NOT NULL,
                        quantity INT NOT NULL,
                        unit_price DECIMAL(10, 2) NOT NULL,
                        FOREIGN KEY (order_id) REFERENCES orders(id),
                        FOREIGN KEY (product_id) REFERENCES products(id)
                    )
                    """);
        }
    }

    /**
     * 写入与 SalesCalculator.main 相同的一组基础订单数据，方便对账。
     */
    public static void seedDefaultData(String jdbcUrl, String username, String password) throws SQLException {
        try (Connection conn = DriverManager.getConnection(jdbcUrl, username, password);
             Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    INSERT INTO products (id, goods_name, catalog_price) VALUES
                        (1, 'Apple', 5.50),
                        (2, 'Banana', 3.20),
                        (3, 'Orange', 6.00)
                    """);

            stmt.execute("""
                    INSERT INTO orders (id, order_date, status) VALUES
                        (1, '2026-12-01', 'COMPLETED'),
                        (2, '2026-12-05', 'COMPLETED'),
                        (3, '2026-12-09', 'COMPLETED'),
                        (4, '2026-12-06', 'CANCELLED'),
                        (5, '2026-12-10', 'COMPLETED')
                    """);

            stmt.execute("""
                    INSERT INTO order_items (order_id, product_id, quantity, unit_price) VALUES
                        (1, 1, 2, 5.50),
                        (2, 2, 4, 3.20),
                        (3, 1, 3, 5.50),
                        (4, 2, 5, 3.20),
                        (5, 3, 1, 6.00)
                    """);
        }
    }
}
