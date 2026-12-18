package com.example.sales.dto;

/**
 * 大模型意图分类枚举：统一使用单词常量（QUERY / CLARIFY / UNSUPPORTED），降低小模型拼写出错概率。
 */
public enum IntentAction {
    QUERY,
    CLARIFY,
    UNSUPPORTED
}
