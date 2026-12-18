package com.example.sales.dto;

/**
 * Text-to-SQL 模型决策枚举：EXECUTE（生成可执行只读 SQL）或 REJECT（越权/写操作/超出范围时拒答）。
 */
public enum Nl2SqlAction {
    EXECUTE,
    REJECT
}
