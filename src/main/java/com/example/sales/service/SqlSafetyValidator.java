package com.example.sales.service;

import com.alibaba.druid.DbType;
import com.alibaba.druid.sql.SQLUtils;
import com.alibaba.druid.sql.ast.SQLStatement;
import com.alibaba.druid.sql.ast.statement.SQLSelectStatement;
import com.example.sales.service.safety.LockOrIntoClauseRule;
import com.example.sales.service.safety.SqlCheckContext;
import com.example.sales.service.safety.SqlSafetyRule;
import com.example.sales.service.safety.UnauthorizedTableRule;
import com.example.sales.service.safety.UnresolvedPlaceholderRule;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 基于 Druid SQL AST（抽象语法树）与责任链的硬性安全校验器：
 * 调度器负责前置解析成单条 SELECT 语法树并打包为 SqlCheckContext，随后按顺序交由规则链逐关检查。
 */
@Service
public class SqlSafetyValidator {

    private final List<SqlSafetyRule> rules;

    @Autowired
    public SqlSafetyValidator() {
        this(List.of(
                new UnresolvedPlaceholderRule(),
                new LockOrIntoClauseRule(),
                new UnauthorizedTableRule()));
    }

    public SqlSafetyValidator(List<SqlSafetyRule> rules) {
        if (rules == null || rules.isEmpty()) {
            throw new IllegalArgumentException("rules must not be empty.");
        }
        this.rules = List.copyOf(rules);
    }

    /**
     * 校验失败时直接抛出 IllegalArgumentException（适合接口/执行层调用，默认按 H2 方言解析）。
     */
    public void validateOrThrow(String sql, Collection<String> allowedTables) {
        validateOrThrow(sql, allowedTables, DbType.h2);
    }

    /**
     * 按指定数据库方言执行安全校验，失败时直接抛出 IllegalArgumentException。
     */
    public void validateOrThrow(String sql, Collection<String> allowedTables, DbType dbType) {
        Optional<String> error = findValidationError(sql, allowedTables, dbType);
        if (error.isPresent()) {
            throw new IllegalArgumentException(error.get());
        }
    }

    /**
     * 对生成 SQL 执行确定性安全检查（默认 H2 方言）：通过返回 Optional.empty()，不通过返回拒绝原因。
     */
    public Optional<String> findValidationError(String sql, Collection<String> allowedTables) {
        return findValidationError(sql, allowedTables, DbType.h2);
    }

    /**
     * 按指定数据库方言执行确定性安全检查（如 DbType.mysql / DbType.h2）。
     */
    public Optional<String> findValidationError(String sql, Collection<String> allowedTables, DbType dbType) {
        if (sql == null || sql.isBlank()) {
            return Optional.of("Generated SQL must not be blank.");
        }
        Set<String> normalizedAllowed = normalizeIdentifiers(allowedTables);
        if (normalizedAllowed.isEmpty()) {
            throw new IllegalArgumentException("allowedTables must not be empty.");
        }

        DbType targetDbType = dbType == null ? DbType.h2 : dbType;
        List<SQLStatement> statements;
        try {
            statements = SQLUtils.parseStatements(sql, targetDbType);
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

        SqlCheckContext context = new SqlCheckContext(sql, statement, normalizedAllowed, targetDbType);
        for (SqlSafetyRule rule : rules) {
            Optional<String> error = rule.check(context);
            if (error.isPresent()) {
                return error;
            }
        }
        return Optional.empty();
    }

    private static Set<String> normalizeIdentifiers(Collection<String> identifiers) {
        Set<String> normalized = new HashSet<>();
        if (identifiers == null) {
            return normalized;
        }
        for (String name : identifiers) {
            if (name != null && !name.isBlank()) {
                normalized.add(SqlCheckContext.stripQuotes(name).toLowerCase(Locale.ROOT));
            }
        }
        return normalized;
    }
}
