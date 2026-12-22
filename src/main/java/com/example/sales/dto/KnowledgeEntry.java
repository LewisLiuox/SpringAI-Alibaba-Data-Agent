package com.example.sales.dto;

import java.util.List;

/**
 * 阶段 6 第 3 节 RAG 业务知识词条（对应知识库中的一条口径说明）：
 * 除正文外携带 active 与 relatedTables 元数据，用于在向量检索时做启用状态与作用域阻断。
 */
public record KnowledgeEntry(
        String id,
        String title,
        String content,
        List<String> relatedTables,
        boolean active
) {
}
