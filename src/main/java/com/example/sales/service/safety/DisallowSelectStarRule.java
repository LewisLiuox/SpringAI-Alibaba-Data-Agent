package com.example.sales.service.safety;

import com.alibaba.druid.sql.ast.expr.SQLAllColumnExpr;
import com.alibaba.druid.sql.ast.expr.SQLPropertyExpr;
import com.alibaba.druid.sql.ast.statement.SQLSelectItem;
import com.alibaba.druid.sql.dialect.mysql.visitor.MySqlASTVisitorAdapter;

import java.util.Optional;

/**
 * 可插拔扩展规则示例：禁止 SELECT * 或 SELECT t.*（不误杀 COUNT(*) 等聚合函数）。
 * 演示责任链无需修改调度器即可按场景组合装配新规则。
 */
public class DisallowSelectStarRule implements SqlSafetyRule {

    @Override
    public Optional<String> check(SqlCheckContext context) {
        boolean[] found = {false};
        context.statement().accept(new MySqlASTVisitorAdapter() {
            @Override
            public boolean visit(SQLSelectItem item) {
                if (item.getExpr() instanceof SQLAllColumnExpr
                        || (item.getExpr() instanceof SQLPropertyExpr prop && "*".equals(prop.getName()))) {
                    found[0] = true;
                }
                return !found[0];
            }
        });
        if (found[0]) {
            return Optional.of("SELECT * is not allowed; please specify explicit column names.");
        }
        return Optional.empty();
    }
}
