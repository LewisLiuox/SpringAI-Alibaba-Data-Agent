package com.example.sales.dto;

import com.example.sales.entity.ProductSales;

import java.math.BigDecimal;

/**
 * HTTP 接口对外返回的只读销量响应 DTO（与内部计算模型 ProductSales 解耦）。
 */
public class ProductSalesResponse {

    private final String goodsName;
    private final int totalCount;
    private final BigDecimal totalAmount;

    public ProductSalesResponse(String goodsName, int totalCount, BigDecimal totalAmount) {
        this.goodsName = goodsName;
        this.totalCount = totalCount;
        this.totalAmount = totalAmount;
    }

    /**
     * 把内部汇总对象转换为对外响应 DTO（不依赖当前对象状态，所以用 static 工厂方法）。
     */
    public static ProductSalesResponse from(ProductSales summary) {
        return new ProductSalesResponse(
                summary.getGoodsName(),
                summary.getTotalCount(),
                summary.getTotalAmount());
    }

    public String getGoodsName() {
        return goodsName;
    }

    public int getTotalCount() {
        return totalCount;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }
}
