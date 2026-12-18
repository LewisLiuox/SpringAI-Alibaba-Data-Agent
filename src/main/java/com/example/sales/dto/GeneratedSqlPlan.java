package com.example.sales.dto;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 大模型针对自然语言提问生成的 Text-to-SQL 结构化输出。
 */
public record GeneratedSqlPlan(
        @JsonPropertyDescription("操作类型：当用户询问商品、订单或销量统计且能基于 Schema 写出只读 SELECT 时填 EXECUTE；当用户要求删改数据、询问未授权表或与本业务无关时填 REJECT。")
        Nl2SqlAction action,

        @JsonPropertyDescription("当 action 为 EXECUTE 时填写单条可执行的 H2 只读 SELECT 语句（不要包含 Markdown 代码块与末尾分号，禁止写操作与 '?' 占位符，未指定条数时默认加 LIMIT 100）；当 action 为 REJECT 时填 null。")
        String sql,

        @JsonPropertyDescription("当 action 为 REJECT 时用简短礼貌的中文说明拒绝原因；当 action 为 EXECUTE 时填 null。")
        String message
) {
}
