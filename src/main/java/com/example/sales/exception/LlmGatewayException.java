package com.example.sales.exception;

/**
 * 上游大模型网关异常（如模型返回了无法解析的 JSON 或空结果），由全局异常处理器映射为 HTTP 502。
 */
public class LlmGatewayException extends RuntimeException {

    public LlmGatewayException(String message) {
        super(message);
    }

    public LlmGatewayException(String message, Throwable cause) {
        super(message, cause);
    }
}
