package com.example.sales.controller;

import com.example.sales.dto.ErrorResponse;
import com.example.sales.exception.LlmGatewayException;
import com.example.sales.exception.ResourceNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.concurrent.RejectedExecutionException;

/**
 * 全局异常处理器：把后端抛出的各类异常统一翻译成明确的 HTTP 状态码与 ErrorResponse JSON。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MissingServletRequestParameterException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleMissingParam(MissingServletRequestParameterException e) {
        return new ErrorResponse("Missing required parameter: " + e.getParameterName() + ".");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return new ErrorResponse("Invalid parameter: " + e.getName() + ".");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleUnreadableMessage(HttpMessageNotReadableException e) {
        return new ErrorResponse("Invalid request body.");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleIllegalArgument(IllegalArgumentException e) {
        return new ErrorResponse(e.getMessage());
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ErrorResponse handleNotFound(ResourceNotFoundException e) {
        return new ErrorResponse(e.getMessage());
    }

    @ExceptionHandler(ResourceAccessException.class)
    @ResponseStatus(HttpStatus.GATEWAY_TIMEOUT)
    public ErrorResponse handleLlmTimeout(ResourceAccessException e) {
        log.error("LLM request timed out or failed to connect.", e);
        return new ErrorResponse("LLM service timed out or is unreachable.");
    }

    @ExceptionHandler({
            LlmGatewayException.class,
            TransientAiException.class,
            NonTransientAiException.class
    })
    @ResponseStatus(HttpStatus.BAD_GATEWAY)
    public ErrorResponse handleLlmGatewayError(RuntimeException e) {
        log.error("LLM service returned an invalid or error response.", e);
        return new ErrorResponse("LLM service returned an invalid response.");
    }

    @ExceptionHandler(RejectedExecutionException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public ErrorResponse handleRejectedExecution(RejectedExecutionException e) {
        log.warn("Task rejected due to thread pool saturation: {}", e.getMessage());
        return new ErrorResponse("Stream service is busy, please retry later.");
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public ErrorResponse handleUnexpectedError(Exception e) {
        log.error("Unexpected error while handling sales request.", e);
        return new ErrorResponse("Internal server error.");
    }
}
