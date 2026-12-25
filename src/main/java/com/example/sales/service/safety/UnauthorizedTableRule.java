package com.example.sales.service.safety;

import com.alibaba.druid.sql.ast.statement.SQLExprTableSource;
import com.alibaba.druid.sql.ast.statement.SQLWithSubqueryClause;
import com.alibaba.druid.sql.dialect.mysql.visitor.MySqlASTVisitorAdapter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 安检规则 3：表白名单权限校验（支持 CTE 别名放行，拦截未授权表与带 schema 前缀的系统表如 mysql.user）。
 */
public class UnauthorizedTableRule implements SqlSafetyRule {

    @Override
    public Optional<String> check(SqlCheckContext context) {
        Set<String> cteAliases = new HashSet<>();
        List<String> unauthorized = new ArrayList<>();

        context.statement().accept(new MySqlASTVisitorAdapter() {
            @Override
            public boolean visit(SQLWithSubqueryClause.Entry cteEntry) {
                if (cteEntry.getAlias() != null) {
                    cteAliases.add(SqlCheckContext.stripQuotes(cteEntry.getAlias()).toLowerCase(Locale.ROOT));
                }
                return true;
            }

            @Override
            public boolean visit(SQLExprTableSource tableSource) {
                // 若带了 schema 前缀（如 information_schema.tables 或 mysql.user），直接判越权
                String schema = tableSource.getSchema();
                String rawTableName = tableSource.getTableName();
                if (schema != null && !schema.isBlank()) {
                    String qualified = SqlCheckContext.stripQuotes(schema)
                            + "." + SqlCheckContext.stripQuotes(rawTableName);
                    unauthorized.add(qualified.toLowerCase(Locale.ROOT));
                    return true;
                }
                if (rawTableName != null && !rawTableName.isBlank()) {
                    String normalized = SqlCheckContext.stripQuotes(rawTableName).toLowerCase(Locale.ROOT);
                    if (!cteAliases.contains(normalized) && !context.allowedTables().contains(normalized)) {
                        unauthorized.add(normalized);
                    }
                }
                return true;
            }
        });

        if (!unauthorized.isEmpty()) {
            return Optional.of("Query references unauthorized tables: " + String.join(", ", unauthorized));
        }
        return Optional.empty();
    }
}
