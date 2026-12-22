package com.example.sales.dto;

/**
 * 阶段 6 Text-to-SQL 状态机运行终态：
 * COMPLETED（校验并执行成功）、REJECTED（越权/无关请求被模型拒答）、
 * FAILED（同 SQL 熔断或超过最大重试次数）、CANCELLED（客户端断连或主动停止）。
 */
public enum SqlWorkflowStatus {
    COMPLETED,
    REJECTED,
    FAILED,
    CANCELLED
}
