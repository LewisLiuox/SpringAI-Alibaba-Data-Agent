package com.example.sales.dto;

/**
 * 统一的 HTTP 错误响应体，对外固定返回 {"message": "..."}。
 */
public class ErrorResponse {

    private final String message;

    public ErrorResponse(String message) {
        this.message = message;
    }

    public String getMessage() {
        return message;
    }
}
