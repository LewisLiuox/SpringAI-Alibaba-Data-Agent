package com.example.sales.dto;

/**
 * 自然语言销量问答接口（POST /api/sales/ask）的 JSON 请求体 DTO。
 */
public record SalesAskRequest(String question) {
}
