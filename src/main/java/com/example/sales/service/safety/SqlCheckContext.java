package com.example.sales.service.safety;

import com.alibaba.druid.DbType;
import com.alibaba.druid.sql.ast.SQLStatement;

import java.util.Set;

/**
 * 责任链规则检查的只读参数包：
 * 把原始 SQL、解析后的语法树、白名单表集合和数据库方言打包传递给每条规则，
 * 避免后续规则需要新字段时改动所有旧规则的方法签名。
 */
public record SqlCheckContext(
        String sql,
        SQLStatement statement,
        Set<String> allowedTables,
        DbType dbType
) {

    /**
     * 去除表名或别名首尾成对的反引号 `...` 或双引号 "..."。
     */
    public static String stripQuotes(String identifier) {
        if (identifier == null) {
            return "";
        }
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
