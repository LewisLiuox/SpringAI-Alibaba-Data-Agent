package com.example.sales.service;

import com.alibaba.druid.DbType;
import com.example.sales.service.safety.DisallowSelectStarRule;
import com.example.sales.service.safety.LockOrIntoClauseRule;
import com.example.sales.service.safety.SqlSafetyRule;
import com.example.sales.service.safety.UnauthorizedTableRule;
import com.example.sales.service.safety.UnresolvedPlaceholderRule;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 阶段 7 B1 SqlSafetyValidator 责任链装配、短路顺序与可插拔扩展规则测试。
 */
class SqlSafetyValidatorChainTest {

    private static final List<String> ALLOWED_TABLES = List.of("products", "orders", "order_items");

    @Test
    void supportsPluggableSelectStarRuleWithoutBreakingCountStar() {
        SqlSafetyValidator strictValidator = new SqlSafetyValidator(List.of(
                new UnresolvedPlaceholderRule(),
                new LockOrIntoClauseRule(),
                new UnauthorizedTableRule(),
                new DisallowSelectStarRule()));

        Optional<String> bareStarError = strictValidator.findValidationError(
                "SELECT * FROM products LIMIT 10", ALLOWED_TABLES, DbType.mysql);
        assertTrue(bareStarError.isPresent());
        assertTrue(bareStarError.get().contains("SELECT *"));

        Optional<String> qualifiedStarError = strictValidator.findValidationError(
                "SELECT p.* FROM products p LIMIT 10", ALLOWED_TABLES, DbType.mysql);
        assertTrue(qualifiedStarError.isPresent());
        assertTrue(qualifiedStarError.get().contains("SELECT *"));

        // 聚合 COUNT(*) 不能被误杀
        Optional<String> countStarError = strictValidator.findValidationError(
                "SELECT COUNT(*) AS total FROM orders WHERE status = 'COMPLETED'", ALLOWED_TABLES, DbType.mysql);
        assertTrue(countStarError.isEmpty());
    }

    @Test
    void enforcesSecurityRuleOrderAndShortCircuitsOnFirstFailure() {
        AtomicInteger laterRuleCalls = new AtomicInteger(0);
        SqlSafetyRule spySelectStarRule = context -> {
            laterRuleCalls.incrementAndGet();
            return new DisallowSelectStarRule().check(context);
        };

        SqlSafetyValidator orderedValidator = new SqlSafetyValidator(List.of(
                new UnresolvedPlaceholderRule(),
                new LockOrIntoClauseRule(),
                new UnauthorizedTableRule(),
                spySelectStarRule));

        // 越权表规则排在禁 SELECT * 前面：遇到 SELECT * FROM mysql.user 必须优先报越权表，且后续规则直接短路不执行
        Optional<String> error = orderedValidator.findValidationError(
                "SELECT * FROM mysql.user", ALLOWED_TABLES, DbType.mysql);
        assertTrue(error.isPresent());
        assertTrue(error.get().contains("mysql.user"));
        assertEquals(0, laterRuleCalls.get(), "Expected chain to short-circuit before later rules.");
    }

    @Test
    void rejectsEmptyRulesList() {
        assertThrows(IllegalArgumentException.class, () -> new SqlSafetyValidator(List.of()));
        assertThrows(IllegalArgumentException.class, () -> new SqlSafetyValidator(null));
    }
}
