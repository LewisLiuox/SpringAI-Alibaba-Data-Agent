package com.example.sales.dto;

/**
 * 阶段 6 第 3 节 RAG 单条召回结果：
 * 封装命中的业务知识词条以及本次查询与该词条的余弦相似度得分（0~1 附近）。
 */
public record RetrievedKnowledge(
        KnowledgeEntry entry,
        double score
) {
}
