package com.example.sales.service;

import com.alibaba.druid.DbType;
import com.alibaba.druid.sql.SQLUtils;
import com.alibaba.druid.sql.ast.SQLStatement;
import com.alibaba.druid.sql.ast.expr.SQLVariantRefExpr;
import com.alibaba.druid.sql.ast.statement.SQLExprTableSource;
import com.alibaba.druid.sql.ast.statement.SQLSelectQueryBlock;
import com.alibaba.druid.sql.ast.statement.SQLSelectStatement;
import com.alibaba.druid.sql.ast.statement.SQLWithSubqueryClause;
import com.alibaba.druid.sql.visitor.SQLASTVisitorAdapter;

import org.apache.ibatis.jdbc.SQL;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 基于 Druid SQL AST（抽象语法树）的硬性安全校验器：
 * 在模型生成的 SQL 到达数据库之前，拦截多语句拼接、写操作、未绑定占位符、加锁写入子句与越权表访问。
 */
@Service
public class SqlSafetyValidator {

    /**
     * 校验失败时直接抛出 IllegalArgumentException（适合接口/执行层调用）。
     */
    public void validateOrThrow(String sql, Collection<String> allowedTables) {
        Optional<String> error = findValidationError(sql, allowedTables);
        if (error.isPresent()) {
            throw new IllegalArgumentException(error.get());
        }
    }

    /**
     * 对生成 SQL 执行确定性安全检查：通过返回 Optional.empty()，不通过返回具体的拒绝原因。
     */
    public Optional<String> findValidationError(String sql, Collection<String> allowedTables) {
        if (sql == null || sql.isBlank()) {
            return Optional.of("Generated SQL must not be blank.");
        }
        Set<String> normalizedAllowed = normalizeIdentifiers(allowedTables);

        if (normalizedAllowed.isEmpty()) {
            throw new IllegalArgumentException("allowedTables must not be empty.");
        }

        List <SQLStatement> statements;
        try {
            statements = SQLUtils.parseStatements(sql, DbType.h2);
        } catch (RuntimeException e) {
            return Optional.of("Generated SQL has invalid syntax.");
        }

        if (statements.size() != 1) {
            return Optional.of("Only a single SQL statement is allowed.");
        }
        SQLStatement statement = statements.get(0);
        if (!(statement instanceof SQLSelectStatement)) {
            return Optional.of("Only read-only SELECT statements are allowed.");
        }

        if (containsUnresolvedPlaceholder(statement)) {
            return Optional.of("Generated SQL contains unresolved '?' placeholders.");
        }
        if (containsLockOrIntoClause(statement)) {
            return Optional.of("SELECT FOR UPDATE or INTO clauses are not allowed.");
        }
        List<String> unauthorizedTables = findUnauthorizedTables(statement, normalizedAllowed);
        if (!unauthorizedTables.isEmpty()) {
            return Optional.of("Query references unauthorized tables: " + String.join(", ", unauthorizedTables));
        }

        return Optional.empty();
    }

    /**
     * 把白名单表名统一去引号、去空格并转为小写，方便与 AST 提取出的表名做忽略大小写比对。
     */
    private static Set<String> normalizeIdentifiers(Collection<String> identifiers) {
        Set<String> normalized = new HashSet<>();
        if (identifiers == null) {
            return normalized;
        }
        for (String name : identifiers) {
            if (name != null && !name.isBlank()) {
                normalized.add(stripQuotes(name).toLowerCase(Locale.ROOT));
            }
        }
        return normalized;
    }

    /**
     * 遍历语法树检查是否残留未替换的 '?' 参数占位符（对照原项目 SqlUtil.containsUnresolvedPlaceholder）。
     */
    private static boolean containsUnresolvedPlaceholder(SQLStatement statement) {
        boolean[] found = {false};
        statement.accept(new SQLASTVisitorAdapter() {
            @Override
            public boolean visit(SQLVariantRefExpr variant) {
                if ("?".equals(variant.getName())) {
                    found[0] = true;
                }
                return !found[0];
            }
        });
        return found[0];
    }

    /**
     * 遍历每个 SELECT 查询块，拦截 SELECT ... FOR UPDATE（加写锁）或 SELECT ... INTO（写表/导出）。
     */
    private static boolean containsLockOrIntoClause(SQLStatement statement) {
        boolean[] found = {false};
        statement.accept(new SQLASTVisitorAdapter() {
            @Override
            public boolean visit(SQLSelectQueryBlock queryBlock) {
                if (queryBlock.isForUpdate() || queryBlock.getInto() != null) {
                    found[0] = true;
                }
                return !found[0];
            }
        });
        return found[0];
    }

    /**
     * 提取整条查询（含 JOIN、子查询、UNION、EXISTS）中引用的真实表名，返回不在白名单中的越权表。
     */
    private static List<String> findUnauthorizedTables(SQLStatement statement, Set<String> normalizedAllowed) {
        Set<String> cteAliases = new HashSet<>();
        List<String> unauthorized = new ArrayList<>();

        statement.accept(new SQLASTVisitorAdapter() {
            @Override
            public boolean visit(SQLWithSubqueryClause.Entry cteEntry) {
                if (cteEntry.getAlias() != null) {
                    cteAliases.add(stripQuotes(cteEntry.getAlias()).toLowerCase(Locale.ROOT));
                }
                return true;
            }

            @Override
            public boolean visit(SQLExprTableSource tableSource) {
                // 若带了 schema 前缀（如 information_schema.tables 或 mysql.user），直接判越权
                String schema = tableSource.getSchema();
                String rawTableName = tableSource.getTableName();
                if (schema != null && !schema.isBlank()) {
                    String qualified = stripQuotes(schema) + "." + stripQuotes(rawTableName);
                    unauthorized.add(qualified.toLowerCase(Locale.ROOT));
                    return true;
                }
                if (rawTableName != null && !rawTableName.isBlank()) {
                    String normalized = stripQuotes(rawTableName).toLowerCase(Locale.ROOT);
                    if (!cteAliases.contains(normalized) && !normalizedAllowed.contains(normalized)) {
                        unauthorized.add(normalized);
                    }
                }
                return true;
            }
        });
        return unauthorized;
    }

    private static String stripQuotes(String identifier) {
        String trimmed = identifier.trim();
        if (trimmed.length() >= 2) {
            char first = trimmed.charAt(0);
            char last = trimmed.charAt(trimmed.length() - 1);
            if ((first == '"' && last == '"') || (first == '`' && last == '`')) {
                return trimmed.substring(1, trimmed.length() - 1);
            }
        }
        return trimmed;
    }
}
