package com.example.sales.exception;

/**
 * 目标资源不存在异常（如按 ID 查询、修改或删除的记录不存在），由全局异常处理器映射为 HTTP 404。
 */
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException(String message) {
        super(message);
    }
}
