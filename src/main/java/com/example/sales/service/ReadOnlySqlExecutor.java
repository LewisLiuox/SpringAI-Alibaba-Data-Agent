package com.example.sales.service;

import com.alibaba.druid.DbType;
import com.example.sales.dto.SqlQueryResult;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 受保护的只读 SQL 执行器：
 * 先经 SqlSafetyValidator 做语法树安检，再以只读连接、超时熔断与最大行数限制执行查询，
 * 并把任意列数/列名的 ResultSet 动态组装成 SqlQueryResult。
 */
@Service
public class ReadOnlySqlExecutor {

    private static final int QUERY_TIMEOUT_SECONDS = 10;
    private static final int MAX_ROWS = 100;

    private final DataSource dataSource;
    private final SqlSafetyValidator sqlSafetyValidator;
    private volatile DbType cachedDbType;

    public ReadOnlySqlExecutor(DataSource dataSource, SqlSafetyValidator sqlSafetyValidator) {
        this.dataSource = dataSource;
        this.sqlSafetyValidator = sqlSafetyValidator;
    }

    /**
     * 安全校验并只读执行一条模型生成的查询 SQL。
     */
    public SqlQueryResult execute(String sql, Collection<String> allowedTables) {
        sqlSafetyValidator.validateOrThrow(sql, allowedTables, resolveDbType());

        try (Connection conn = dataSource.getConnection()) {
            boolean originalReadOnly = conn.isReadOnly();
            conn.setReadOnly(true);
            try (Statement stmt = conn.createStatement()) {
                stmt.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
                stmt.setMaxRows(MAX_ROWS);
                try (ResultSet rs = stmt.executeQuery(sql)) {
                    return extractResult(rs);
                }
            } finally {
                // 连接来自 HikariCP 连接池会被复用，归还前必须恢复原 readOnly 状态，避免误伤后续写业务
                try {
                    conn.setReadOnly(originalReadOnly);
                } catch (SQLException ignored) {
                    // 忽略归还恢复失败，防止掩盖主异常
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to execute generated SQL: " + e.getMessage(), e);
        }
    }

    /**
     * 从动态 JDBC ResultSet 中提取表头列名列表与每一行数据（支持任意列数与空结果）。
     */
    static SqlQueryResult extractResult(ResultSet rs) throws SQLException {
        ResultSetMetaData metaData = rs.getMetaData();
        int columnCount = metaData.getColumnCount();
        
        List<String> columns = new ArrayList<>();
        for (int i = 1; i <= columnCount; i++) {
            String label = metaData.getColumnLabel(i);
            columns.add(label == null ? "col_" + i : label.toLowerCase(Locale.ROOT));
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        while (rs.next()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 1; i <= columnCount; i++) {
                row.put(columns.get(i - 1), rs.getObject(i));
            }
            rows.add(row);
        }
        return new SqlQueryResult(columns, rows);
    }

    /**
     * 从当前数据源元数据识别 SQL 方言（首次探测后缓存），让 Druid AST 按对应数据库规则校验。
     */
    private DbType resolveDbType() {
        DbType existing = cachedDbType;
        if (existing != null) {
            return existing;
        }
        try (Connection conn = dataSource.getConnection()) {
            String product = conn.getMetaData().getDatabaseProductName();
            String lower = product == null ? "" : product.toLowerCase(Locale.ROOT);
            DbType detected = lower.contains("mysql") ? DbType.mysql : DbType.h2;
            cachedDbType = detected;
            return detected;
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to detect database dialect: " + e.getMessage(), e);
        }
    }
}
