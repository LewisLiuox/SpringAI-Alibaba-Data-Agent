package com.example.sales.service;

import com.example.sales.dto.KnowledgeEntry;
import com.example.sales.dto.RetrievedKnowledge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 阶段 6 第 3 节 RAG 业务口径检索服务（对照原项目 EvidenceRecallNode / AgentVectorStoreServiceImpl）：
 * 1. 启动后在首次查询时懒加载调用 EmbeddingModel，把内置业务词条批量编码成向量并缓存；
 * 2. 查询时先做 active 与 relatedTables 元数据过滤，再计算余弦相似度、按阈值与 Top-K 截断返回；
 * 3. 外层 retrieveEvidence 提供优雅降级：超时或报错时不拖垮主查询，回退到默认基础口径。
 */
@Service
public class KnowledgeRetrievalService {

    static final String DEFAULT_EVIDENCE =
            "已完成订单指 orders.status = 'COMPLETED'；日期区间统一采用左闭右开 [start, end)。";
    static final int DEFAULT_TOP_K = 3;
    static final double DEFAULT_MIN_SCORE = 0.45;

    private static final Logger log = LoggerFactory.getLogger(KnowledgeRetrievalService.class);

    private final EmbeddingModel embeddingModel;
    private final List<KnowledgeEntry> entries;
    private final Map<String, float[]> embeddingCache = new ConcurrentHashMap<>();
    private volatile boolean indexed = false;

    @Autowired
    public KnowledgeRetrievalService(EmbeddingModel embeddingModel) {
        this(embeddingModel, defaultEntries());
    }

    KnowledgeRetrievalService(EmbeddingModel embeddingModel, List<KnowledgeEntry> entries) {
        this.embeddingModel = embeddingModel;
        this.entries = List.copyOf(entries);
    }

    /**
     * 按问题语义检索最相关的业务知识词条（入口卫语句、词条向量缓存与辅助方法已写好）。
     */
    public List<RetrievedKnowledge> search(
            String question,
            List<String> allowedTables,
            int topK,
            double minScore) {
        if (question == null || question.isBlank() || topK <= 0) {
            return List.of();
        }
        ensureEntriesEmbedded();

        float[] queryVector = embeddingModel.embed(question);
        List<RetrievedKnowledge> hits = new ArrayList<>();
        for (KnowledgeEntry entry : entries) {
            if (!entry.active() || !isAllowedForTables(entry, allowedTables)) {
                continue;
            }
            float[] entryVector = embeddingCache.get(entry.id());
            if (entryVector == null) {
                continue;
            }
            double score = cosineSimilarity(entryVector, queryVector);
            if (score >= minScore) {
                hits.add(new RetrievedKnowledge(entry, score));
            }
        }
        hits.sort(Comparator.comparingDouble(RetrievedKnowledge::score).reversed());
        if (hits.size() > topK) {
            return List.copyOf(hits.subList(0, topK));
        }
        return List.copyOf(hits);
    }

    /**
     * 供工作流节点调用的带降级入口：检索失败或 0 命中时回退到默认基础口径。
     */
    public String retrieveEvidence(String question, List<String> allowedTables) {
        try {
            List<RetrievedKnowledge> hits = search(question, allowedTables, DEFAULT_TOP_K, DEFAULT_MIN_SCORE);
            if (hits.isEmpty()) {
                log.info("No knowledge entries met minScore={}; using default evidence.", DEFAULT_MIN_SCORE);
                return defaultEvidenceFor(allowedTables);
            }
            List<KnowledgeEntry> matched = new ArrayList<>(hits.size());
            for (RetrievedKnowledge hit : hits) {
                matched.add(hit.entry());
            }
            return formatEntries(matched);
        } catch (RuntimeException e) {
            log.warn("RAG knowledge retrieval failed; falling back to default evidence.", e);
            return defaultEvidenceFor(allowedTables);
        }
    }

    /**
     * 评测对照专用：不经向量精简，直接拼出当前作用域内全部启用口径（用于量化对比上下文精简的 Token 节省）。
     */
    public String formatAllActiveEvidence(List<String> allowedTables) {
        List<KnowledgeEntry> activeEntries = new ArrayList<>();
        for (KnowledgeEntry entry : entries) {
            if (entry.active() && isAllowedForTables(entry, allowedTables)) {
                activeEntries.add(entry);
            }
        }
        return activeEntries.isEmpty() ? defaultEvidenceFor(allowedTables) : formatEntries(activeEntries);
    }

    static String defaultEvidenceFor(List<String> allowedTables) {
        if (allowedTables != null) {
            for (String table : allowedTables) {
                if ("orders".equalsIgnoreCase(table)) {
                    return DEFAULT_EVIDENCE;
                }
            }
        }
        return "当前授权范围内无关联订单业务口径规则，请严格基于已授权的表结构生成只读查询。";
    }

    private synchronized void ensureEntriesEmbedded() {
        if (indexed || entries.isEmpty()) {
            return;
        }
        List<String> texts = new ArrayList<>(entries.size());
        for (KnowledgeEntry entry : entries) {
            texts.add(entry.title() + "\n" + entry.content());
        }
        List<float[]> vectors = embeddingModel.embed(texts);
        for (int i = 0; i < entries.size() && i < vectors.size(); i++) {
            embeddingCache.put(entries.get(i).id(), vectors.get(i));
        }
        indexed = true;
    }

    static boolean isAllowedForTables(KnowledgeEntry entry, List<String> allowedTables) {
        if (entry == null || entry.relatedTables() == null || entry.relatedTables().isEmpty()) {
            return false;
        }
        if (allowedTables == null || allowedTables.isEmpty()) {
            return false;
        }
        Set<String> allowedSet = new HashSet<>();
        for (String table : allowedTables) {
            if (table != null) {
                allowedSet.add(table.toLowerCase(Locale.ROOT));
            }
        }
        for (String requiredTable : entry.relatedTables()) {
            if (requiredTable == null || !allowedSet.contains(requiredTable.toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        return true;
    }

    static double cosineSimilarity(float[] vectorA, float[] vectorB) {
        if (vectorA == null || vectorB == null || vectorA.length == 0 || vectorA.length != vectorB.length) {
            return 0.0;
        }
        double dotProduct = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (int i = 0; i < vectorA.length; i++) {
            dotProduct += (double) vectorA[i] * vectorB[i];
            normA += (double) vectorA[i] * vectorA[i];
            normB += (double) vectorB[i] * vectorB[i];
        }
        if (normA == 0.0 || normB == 0.0) {
            return 0.0;
        }
        return dotProduct / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    private static String formatEntries(List<KnowledgeEntry> selected) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < selected.size(); i++) {
            KnowledgeEntry entry = selected.get(i);
            if (i > 0) {
                sb.append("\n");
            }
            sb.append(i + 1)
                    .append(". [")
                    .append(entry.title())
                    .append("] ")
                    .append(entry.content());
        }
        return sb.toString();
    }

    static List<KnowledgeEntry> defaultEntries() {
        return List.of(
                new KnowledgeEntry(
                        "gmv_revenue",
                        "GMV 与有效营收口径",
                        "GMV（商品交易总额 / 有效营收 / 成交额）只统计已完成订单（orders.status = 'COMPLETED'），"
                                + "按明细实付金额 SUM(order_items.quantity * order_items.unit_price) 计算，不得使用 products.catalog_price。",
                        List.of("orders", "order_items"),
                        true),
                new KnowledgeEntry(
                        "hot_product",
                        "爆品 / 明星商品判定口径",
                        "爆品（热销明星商品）指统计周期内已完成订单（orders.status = 'COMPLETED'）中，"
                                + "单品累计销量 SUM(order_items.quantity) >= 5 的商品，通常按销量降序、商品名升序排列。",
                        List.of("products", "orders", "order_items"),
                        true),
                new KnowledgeEntry(
                        "order_aov",
                        "客单价 / 均单金额口径",
                        "订单均价（客单价 / 每笔订单平均金额）指已完成订单的总成交额除以去重订单数，"
                                + "公式为 SUM(order_items.quantity * order_items.unit_price) / COUNT(DISTINCT orders.id)。",
                        List.of("orders", "order_items"),
                        true),
                new KnowledgeEntry(
                        "cancelled_orders",
                        "取消订单与退单统计口径",
                        "退单、取消订单或废单对应 orders.status = 'CANCELLED'。查询有效销量与营收时必须排除取消订单；"
                                + "仅当用户明确询问取消订单或退单金额时才筛选 status = 'CANCELLED'。",
                        List.of("orders", "order_items"),
                        true),
                new KnowledgeEntry(
                        "date_window",
                        "订单日期区间口径",
                        "订单时间筛选统一使用 orders.order_date，日期区间采用左闭右开 [startDate, endDate)，"
                                + "例如 2026 年 12 月写作 orders.order_date >= '2026-12-01' AND orders.order_date < '2027-01-01'。",
                        List.of("orders"),
                        true),
                new KnowledgeEntry(
                        "draft_promo_rule",
                        "双十一虚拟补贴草稿（未生效）",
                        "【草稿未启用】所有订单金额统一按 8 折计入补贴后实收（0.8 * order_items.quantity * order_items.unit_price）。",
                        List.of("orders", "order_items"),
                        false),
                new KnowledgeEntry(
                        "hr_attendance_rule",
                        "员工考勤绩效口径（非销售表）",
                        "员工考勤达标按出勤天数 >= 22 统计（仅用于 employee_attendance 表，不适用于商品销量域）。",
                        List.of("employee_attendance"),
                        true)
        );
    }
}
