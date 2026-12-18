package com.example.sales.dto;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.time.LocalDate;

/**
 * 大模型抽取出来的结构化查询意图（注意：只包含查询条件与澄清/范围状态，不包含真实销量数字）。
 */
public record SalesQueryIntent(
        @JsonPropertyDescription("操作类型：日期范围明确时填 QUERY；缺日期或排序口径有歧义时填 CLARIFY；与商品销量统计无关时填 UNSUPPORTED。")
        IntentAction action,

        @JsonPropertyDescription("订单状态筛选：只能填 \"COMPLETED\" 或 \"CANCELLED\"，未指定时默认 \"COMPLETED\"。")
        String status,

        @JsonPropertyDescription("当 action 为 QUERY 时必填的起始日期（包含），格式为 YYYY-MM-DD；否则填 null。")
        LocalDate startDate,

        @JsonPropertyDescription("当 action 为 QUERY 时必填的结束日期（排除），格式为 YYYY-MM-DD；否则填 null。")
        LocalDate endDate,

        @JsonPropertyDescription("排序字段：按销量填 \"COUNT\"，按销售额填 \"AMOUNT\"；问销量且未指定时默认 \"COUNT\"。")
        String sortBy,

        @JsonPropertyDescription("当 action 不是 QUERY 时，用简短礼貌的中文向用户追问缺失条件或说明超出业务范围；当 action 为 QUERY 时填 null。")
        String message
) {
}
