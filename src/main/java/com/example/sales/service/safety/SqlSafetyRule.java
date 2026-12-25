package com.example.sales.service.safety;

import java.util.Optional;

/**
 * SQL 安全安检规则统一接口：每条规则只聚焦一项检查，
 * 通过返回 Optional.empty()，拦截则返回携带原因的 Optional.of(...)。
 */
public interface SqlSafetyRule {

    Optional<String> check(SqlCheckContext context);
}
