package com.example.sales.dto;

/**
 * POST /api/sales/nl2sql 对外返回的 Text-to-SQL 查询结果 DTO。
 */
public record SalesNl2SqlResponse(
        Nl2SqlAction action,
        String sql,
        String message,
        SqlQueryResult result
) {

    public static SalesNl2SqlResponse ofExecute(String sql, SqlQueryResult result) {
        return new SalesNl2SqlResponse(Nl2SqlAction.EXECUTE, sql, null, result);
    }

    public static SalesNl2SqlResponse ofReject(String message) {
        return new SalesNl2SqlResponse(Nl2SqlAction.REJECT, null, message, null);
    }
}
