package com.example.sales.repository;

import com.example.sales.entity.ProductSales;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 使用 JDBC 查询数据库中的销量与销售额汇总（通过注入 Spring 托管的 DataSource 获取连接）。
 */
@Repository
public class JdbcSalesRepository implements SalesRepository {

    private final DataSource dataSource;

    public JdbcSalesRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public static void main(String[] args) throws SQLException {
        String url = H2SalesDatabase.memoryUrl("sales_demo");
        H2SalesDatabase.resetSchema(url, "sa", "");
        H2SalesDatabase.seedDefaultData(url, "sa", "");

        DataSource dataSource = new DriverManagerDataSource(url, "sa", "");
        SalesRepository repository = new JdbcSalesRepository(dataSource);
        LocalDate startDate = LocalDate.of(2026, 12, 1);
        LocalDate endDate = LocalDate.of(2026, 12, 10);

        System.out.println("H2 Sorted by COUNT: " + repository.findCompletedSales(startDate, endDate, "COUNT"));
        System.out.println("H2 Sorted by AMOUNT: " + repository.findCompletedSales(startDate, endDate, "AMOUNT"));
    }

    /**
     * 统计 [startDate, endDate) 时间段内已完成订单的各商品销量与销售额，并按 sortBy 排序。
     */
    @Override
    public List<ProductSales> findCompletedSales(LocalDate startDate, LocalDate endDate, String sortBy) {
        return findSalesByStatus("COMPLETED", startDate, endDate, sortBy);
    }

    @Override
    public List<ProductSales> findSalesByStatus(String status, LocalDate startDate, LocalDate endDate, String sortBy) {

        if (!"COMPLETED".equals(status) && !"CANCELLED".equals(status)) {
            throw new IllegalArgumentException("invalid status.");
        }
        if (startDate == null || endDate == null) {
            throw new IllegalArgumentException("startDate and endDate must not be null.");
        }
        // 字符串比较内容必须用 .equals（"常量".equals(...) 还能防 null），且要用 &&：既不是 COUNT 也不是 AMOUNT 才报错
        if (!"COUNT".equals(sortBy) && !"AMOUNT".equals(sortBy)) {
            throw new IllegalArgumentException("sortBy must be COUNT or AMOUNT.");
        }
        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("endDate must not be before startDate.");
        }
        if (startDate.isEqual(endDate)) {
            return List.of();
        }

        // 白名单分支：根据 sortBy 选择固定且安全的排序片段（列名不能用 ? 占位符）
        String orderByClause;
        if ("COUNT".equals(sortBy)) {
            orderByClause = "total_count DESC, p.goods_name ASC";
        } else {
            orderByClause = "total_amount DESC, p.goods_name ASC";
        }

        String sql = """
                SELECT p.goods_name,
                       SUM(oi.quantity) AS total_count,
                       SUM(oi.quantity * oi.unit_price) AS total_amount
                FROM orders o
                JOIN order_items oi ON o.id = oi.order_id
                JOIN products p ON oi.product_id = p.id
                WHERE o.status = ?
                  AND o.order_date >= ?
                  AND o.order_date < ?
                GROUP BY p.id, p.goods_name
                """
                + "ORDER BY " + orderByClause;

        List<ProductSales> result = new ArrayList<>();

        // 外层 try(...) 自动关闭 Connection 和 PreparedStatement；
        // 把底层 SQLException 包装成非受检异常抛出，避免把 JDBC 细节泄漏到 SalesRepository 接口签名上
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            // 给 SQL 里的第 1 个 ? 绑定订单状态，第 2、3 个 ? 绑定起止日期（序号从 1 开始）
            ps.setString(1, status);
            ps.setDate(2, Date.valueOf(startDate));
            ps.setDate(3, Date.valueOf(endDate));

            // 内层 try(...) 执行查询并自动关闭 ResultSet
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String goodsName = rs.getString("goods_name");
                    int totalCount = rs.getInt("total_count");
                    BigDecimal totalAmount = rs.getBigDecimal("total_amount");
                    result.add(new ProductSales(goodsName, totalCount, totalAmount));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to query sales from database.", e);
        }

        return result;
    }

    /**
     * 在同一个 JDBC 事务内创建订单主表与一条订单明细；任一步失败则整笔回滚并向外抛异常。
     */
    public void createOrder(
            int orderId,
            LocalDate orderDate,
            String status,
            int productId,
            int quantity,
            BigDecimal unitPrice) throws SQLException {
        validateCreateOrderArgs(orderDate, status, quantity, unitPrice);

        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);

            try {
                insertOrder(conn, orderId, orderDate, status);
                insertOrderItem(conn, orderId, productId, quantity, unitPrice);
                conn.commit();
            } catch (Exception e) {
                conn.rollback();
                throw e;
            }
        }
    }

    // 仅内部使用的参数校验（不依赖实例字段，所以写成 private static）
    private static void validateCreateOrderArgs(
            LocalDate orderDate, String status, int quantity, BigDecimal unitPrice) {
        if (orderDate == null) {
            throw new IllegalArgumentException("orderDate must not be null.");
        }
        if (!"COMPLETED".equals(status) && !"CANCELLED".equals(status)) {
            throw new IllegalArgumentException("status must be COMPLETED or CANCELLED.");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be greater than 0.");
        }
        if (unitPrice == null || unitPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("unitPrice must be greater than 0.");
        }
    }

    // 注意：必须接收调用方传进来的同一个 conn，才能落在同一事务内
    private static void insertOrder(Connection conn, int orderId, LocalDate orderDate, String status)
            throws SQLException {
        String sql = "INSERT INTO orders (id, order_date, status) VALUES (?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, orderId);
            ps.setDate(2, Date.valueOf(orderDate));
            ps.setString(3, status);
            ps.executeUpdate();
        }
    }

    private static void insertOrderItem(
            Connection conn, int orderId, int productId, int quantity, BigDecimal unitPrice) throws SQLException {
        String sql = "INSERT INTO order_items (order_id, product_id, quantity, unit_price) VALUES (?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, orderId);
            ps.setInt(2, productId);
            ps.setInt(3, quantity);
            ps.setBigDecimal(4, unitPrice);
            ps.executeUpdate();
        }
    }
}
