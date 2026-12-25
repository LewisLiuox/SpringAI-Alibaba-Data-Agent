package com.example.sales.service.safety;

import com.alibaba.druid.sql.ast.expr.SQLVariantRefExpr;
import com.alibaba.druid.sql.dialect.mysql.visitor.MySqlASTVisitorAdapter;

import java.util.Optional;

/**
 * 安检规则 1：拦截大模型漏填参数的 '?' 未绑定占位符（对照原项目 SqlUtil.containsUnresolvedPlaceholder）。
 */
public class UnresolvedPlaceholderRule implements SqlSafetyRule {

    @Override
    public Optional<String> check(SqlCheckContext context) {
        boolean[] found = {false};
        context.statement().accept(new MySqlASTVisitorAdapter() {
            @Override
            public boolean visit(SQLVariantRefExpr variant) {
                if ("?".equals(variant.getName())) {
                    found[0] = true;
                }
                return !found[0];
            }
        });
        if (found[0]) {
            return Optional.of("Generated SQL contains unresolved '?' placeholders.");
        }
        return Optional.empty();
    }
}
