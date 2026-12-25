package com.example.sales.service;

import com.example.sales.dto.ColumnMetadata;
import com.example.sales.dto.ForeignKeyMetadata;
import com.example.sales.dto.TableMetadata;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 通过 JDBC DatabaseMetaData 从当前数据库现场读取白名单表的真实列、主外键与列样本值，
 * 并将其格式化为喂给 Text-to-SQL 大模型的 Schema 上下文文本。
 */
@Service
public class SchemaMetadataService {

    private static final int DEFAULT_SAMPLE_LIMIT = 3;

    private final DataSource dataSource;

    public SchemaMetadataService(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /**
     * 按白名单顺序读取允许模型访问的表元数据（自动屏蔽 preset_query 等非白名单表）。
     */
    public List<TableMetadata> loadAllowedTables(Collection<String> allowedTables) {
        if (allowedTables == null || allowedTables.isEmpty()) {
            throw new IllegalArgumentException("allowedTables must not be empty.");
        }

        LinkedHashSet<String> normalizedAllowed = new LinkedHashSet<>();
        for (String table : allowedTables) {
            if (table == null || table.isBlank()) {
                throw new IllegalArgumentException("allowed table name must not be blank.");
            }
            normalizedAllowed.add(table.trim().toLowerCase(Locale.ROOT));
        }

        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData metaData = conn.getMetaData();
            String catalog = conn.getCatalog();
            String schema = conn.getSchema();
            // 动态读取当前数据库方言的标识符引号（H2 返回双引号 "，MySQL 默认返回反引号 `）
            String identifierQuote = resolveIdentifierQuote(metaData);

            // 1. 先定位数据库里的真实表名（兼容 H2 默认大写与 MySQL 小写）
            Map<String, String> actualTableNames = findMatchingActualTableNames(metaData, catalog, schema, normalizedAllowed);

            List<TableMetadata> result = new ArrayList<>();
            for (String normalizedName : normalizedAllowed) {
                String actualTableName = actualTableNames.get(normalizedName);
                if (actualTableName == null) {
                    throw new IllegalArgumentException("Allowed table not found in database: " + normalizedName);
                }
                Set<String> primaryKeys = loadPrimaryKeys(metaData, catalog, schema, actualTableName);
                List<ColumnMetadata> columns = loadColumns(conn, metaData, catalog, schema, actualTableName, primaryKeys, identifierQuote);
                List<ForeignKeyMetadata> foreignKeys = loadForeignKeys(metaData, catalog, schema, actualTableName);
                result.add(new TableMetadata(normalizedName, columns, foreignKeys));
            }
            return result;
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to load database schema metadata.", e);
        }
    }

    /**
     * 把表结构元数据拼成清晰、可追溯的文本，准备放入 Text-to-SQL 的提示词。
     */
    public String formatPromptSchema(List<TableMetadata> tables) {
        if (tables == null || tables.isEmpty()) {
            throw new IllegalArgumentException("tables must not be empty.");
        }
        StringBuilder sb = new StringBuilder();
        for (TableMetadata table : tables) {
            sb.append("Table: ").append(table.tableName()).append("\n");
            sb.append("Columns:\n");
            for (ColumnMetadata column : table.columns()) {
                sb.append("  - ").append(column.name()).append(" ").append(column.typeName());
                if (column.primaryKey()) {
                    sb.append(" (PK)");
                }
                if (column.samples() != null && !column.samples().isEmpty()) {
                    sb.append(" [samples: ")
                            .append(String.join(", ", column.samples()))
                            .append("]");
                }
                sb.append("\n");
            }

            if (!table.foreignKeys().isEmpty()) {
                sb.append("Foreign Keys:\n");
                for (ForeignKeyMetadata fk : table.foreignKeys()) {
                    sb.append("  - ")
                            .append(table.tableName())
                            .append(".")
                            .append(fk.columnName())
                            .append(" -> ")
                            .append(fk.referencedTable())
                            .append(".")
                            .append(fk.referencedColumn())
                            .append("\n");
                }
            }

            sb.append("\n");
        }
        return sb.toString().trim();
    }

    private static Map<String, String> findMatchingActualTableNames(
            DatabaseMetaData metaData,
            String catalog,
            String schema,
            Set<String> normalizedAllowed) throws SQLException {
        Map<String, String> matched = new HashMap<>();
        try (ResultSet rs = metaData.getTables(catalog, schema, "%", new String[]{"TABLE"})) {
            while (rs.next()) {
                String actualName = rs.getString("TABLE_NAME");
                if (actualName != null) {
                    String lower = actualName.toLowerCase(Locale.ROOT);
                    if (normalizedAllowed.contains(lower)) {
                        matched.put(lower, actualName);
                    }
                }
            }
        }
        return matched;
    }

    private static Set<String> loadPrimaryKeys(
            DatabaseMetaData metaData,
            String catalog,
            String schema,
            String actualTableName) throws SQLException {
        Set<String> keys = new HashSet<>();
        try (ResultSet rs = metaData.getPrimaryKeys(catalog, schema, actualTableName)) {
            while (rs.next()) {
                String columnName = rs.getString("COLUMN_NAME");
                if (columnName != null) {
                    keys.add(columnName.toLowerCase(Locale.ROOT));
                }
            }
        }
        return keys;
    }

    private static List<ColumnMetadata> loadColumns(
            Connection conn,
            DatabaseMetaData metaData,
            String catalog,
            String schema,
            String actualTableName,
            Set<String> primaryKeys,
            String identifierQuote) throws SQLException {
        List<ColumnMetadata> columns = new ArrayList<>();
        try (ResultSet rs = metaData.getColumns(catalog, schema, actualTableName, "%")) {
            while (rs.next()) {
                String actualColName = rs.getString("COLUMN_NAME");
                String normalizedColName = actualColName.toLowerCase(Locale.ROOT);
                String formattedType = formatColumnType(
                        rs.getString("TYPE_NAME"),
                        rs.getInt("COLUMN_SIZE"),
                        rs.getInt("DECIMAL_DIGITS"));
                boolean nullable = rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls;
                boolean isPrimaryKey = primaryKeys.contains(normalizedColName);
                List<String> samples = loadDistinctSamples(conn, actualTableName, actualColName, identifierQuote);
                columns.add(new ColumnMetadata(normalizedColName, formattedType, nullable, isPrimaryKey, samples));
            }
        }
        return columns;
    }

    private static List<ForeignKeyMetadata> loadForeignKeys(
            DatabaseMetaData metaData,
            String catalog,
            String schema,
            String actualTableName) throws SQLException {
        List<ForeignKeyMetadata> foreignKeys = new ArrayList<>();
        try (ResultSet rs = metaData.getImportedKeys(catalog, schema, actualTableName)) {
            while (rs.next()) {
                String fkColumn = rs.getString("FKCOLUMN_NAME").toLowerCase(Locale.ROOT);
                String pkTable = rs.getString("PKTABLE_NAME").toLowerCase(Locale.ROOT);
                String pkColumn = rs.getString("PKCOLUMN_NAME").toLowerCase(Locale.ROOT);
                foreignKeys.add(new ForeignKeyMetadata(fkColumn, pkTable, pkColumn));
            }
        }
        return foreignKeys;
    }

    private static List<String> loadDistinctSamples(
            Connection conn,
            String actualTableName,
            String actualColName,
            String identifierQuote)
            throws SQLException {
        String quotedTable = quoteIdentifier(actualTableName, identifierQuote);
        String quotedCol = quoteIdentifier(actualColName, identifierQuote);
        String sql = "SELECT DISTINCT " + quotedCol + " FROM " + quotedTable
                + " WHERE " + quotedCol + " IS NOT NULL ORDER BY " + quotedCol
                + " LIMIT " + DEFAULT_SAMPLE_LIMIT;
        List<String> samples = new ArrayList<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                String value = rs.getString(1);
                if (value != null) {
                    samples.add(value);
                }
            }
        }
        return samples;
    }

    private static String resolveIdentifierQuote(DatabaseMetaData metaData) throws SQLException {
        String rawQuote = metaData.getIdentifierQuoteString();
        if (rawQuote == null || rawQuote.isBlank()) {
            return "";
        }
        return rawQuote;
    }

    private static String quoteIdentifier(String identifier, String quote) {
        if (quote.isEmpty()) {
            return identifier;
        }
        return quote + identifier.replace(quote, quote + quote) + quote;
    }

    private static String formatColumnType(String typeName, int columnSize, int decimalDigits) {
        if (typeName == null) {
            return "UNKNOWN";
        }
        String upper = typeName.toUpperCase(Locale.ROOT);
        if (upper.contains("CHAR")) {
            return upper + "(" + columnSize + ")";
        }
        if (upper.contains("DECIMAL") || upper.contains("NUMERIC")) {
            return upper + "(" + columnSize + "," + decimalDigits + ")";
        }
        return upper;
    }
}
