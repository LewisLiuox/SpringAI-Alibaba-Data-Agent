package com.example.sales.entity;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 订单明细数据模型（拆包后改为私有字段 + public getter，供 service 等其他子包安全读取）。
 */
public class Order {

    private final int orderId;
    private final String goodsName;
    private final String status;
    private final int goodsCount;
    private final BigDecimal unitPrice;
    private final LocalDate orderDate;

    public Order(int orderId, String goodsName, String status, int goodsCount, BigDecimal unitPrice, LocalDate orderDate) {
        this.orderId = orderId;
        this.goodsName = goodsName;
        this.status = status;
        this.goodsCount = goodsCount;
        this.unitPrice = unitPrice;
        this.orderDate = orderDate;
    }

    public int getOrderId() {
        return orderId;
    }

    public String getGoodsName() {
        return goodsName;
    }

    public String getStatus() {
        return status;
    }

    public int getGoodsCount() {
        return goodsCount;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public LocalDate getOrderDate() {
        return orderDate;
    }
}
