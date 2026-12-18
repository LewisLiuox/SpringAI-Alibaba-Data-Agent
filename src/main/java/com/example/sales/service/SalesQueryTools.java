package com.example.sales.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 暴露给大模型按需调用的本地 Java 工具集：用于提供系统当前日期与商品销量业务口径。
 */
public class SalesQueryTools {

    private static final Logger log = LoggerFactory.getLogger(SalesQueryTools.class);

    private final LocalDate referenceDate;
    private final AtomicInteger callCount = new AtomicInteger(0);

    public SalesQueryTools(LocalDate referenceDate) {
        this.referenceDate = referenceDate;
    }

    @Tool(description = "读取当前系统日期以及商品销量查询支持的业务口径（日期区间规则、订单状态、排序字段与最大天数限制）。仅在问题涉及商品销量查询且需要日期或口径时调用。")
    public String getSalesBusinessRules(
            @ToolParam(description = "固定填 \"sales_rules\"") String topic) {
        int currentCount = callCount.incrementAndGet();
        log.info(">>> [Tool Executed #{}] Java local tool getSalesBusinessRules(topic={}) invoked! referenceDate={}",
                currentCount, topic, referenceDate);
        return """
                当前系统日期：%s
                日期区间规则：左闭右开 [startDate, endDate)，startDate 包含、endDate 排除；单次跨度最多 90 天。
                例如：若今天是 2026-12-16 且用户问“上个月”，则 startDate=2026-11-01，endDate=2026-12-01。
                允许的订单状态 status："COMPLETED"（已完成，默认）或 "CANCELLED"（已取消）。
                允许的排序字段 sortBy："COUNT"（按销量，默认）或 "AMOUNT"（按销售额）。
                """.formatted(referenceDate);
    }

    public int getCallCount() {
        return callCount.get();
    }
}
