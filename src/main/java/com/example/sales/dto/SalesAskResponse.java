package com.example.sales.dto;

import java.util.List;

/**
 * 自然语言销量问答接口（POST /api/sales/ask）的 JSON 响应 DTO。
 */
public record SalesAskResponse(
        IntentAction action,
        SalesQueryIntent intent,
        String message,
        List<ProductSalesResponse> sales
) {

    public static SalesAskResponse ofQuery(SalesQueryIntent intent, List<ProductSalesResponse> sales) {
        return new SalesAskResponse(IntentAction.QUERY, intent, null, sales);
    }

    public static SalesAskResponse ofMessage(SalesQueryIntent intent) {
        return new SalesAskResponse(intent.action(), intent, intent.message(), List.of());
    }
}
