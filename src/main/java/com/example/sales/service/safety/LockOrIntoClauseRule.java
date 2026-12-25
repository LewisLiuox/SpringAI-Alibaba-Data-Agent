package com.example.sales.service.safety;

import com.alibaba.druid.sql.ast.statement.SQLSelectQueryBlock;
import com.alibaba.druid.sql.dialect.mysql.ast.statement.MySqlSelectQueryBlock;
import com.alibaba.druid.sql.dialect.mysql.visitor.MySqlASTVisitorAdapter;

import java.util.Optional;

/**
 * 安检规则 2：拦截带写锁或写文件副作用的 SELECT 子句（FOR UPDATE / FOR SHARE / LOCK IN SHARE MODE / INTO）。
 */
public class LockOrIntoClauseRule implements SqlSafetyRule {

    @Override
    public Optional<String> check(SqlCheckContext context) {
        boolean[] found = {false};
        context.statement().accept(new MySqlASTVisitorAdapter() {
            @Override
            public boolean visit(SQLSelectQueryBlock queryBlock) {
                if (hasLockOrIntoClause(queryBlock)) {
                    found[0] = true;
                }
                return !found[0];
            }
        });
        if (found[0]) {
            return Optional.of(
                    "SELECT locking (FOR UPDATE/FOR SHARE/LOCK IN SHARE MODE) or INTO clauses are not allowed.");
        }
        return Optional.empty();
    }

    private static boolean hasLockOrIntoClause(SQLSelectQueryBlock queryBlock) {
        if (queryBlock.isForUpdate() || queryBlock.isForShare() || queryBlock.getInto() != null) {
            return true;
        }
        return queryBlock instanceof MySqlSelectQueryBlock mySqlBlock && mySqlBlock.isLockInShareMode();
    }
}
