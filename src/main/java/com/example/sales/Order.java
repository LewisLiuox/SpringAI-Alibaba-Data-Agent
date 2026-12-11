package com.example.sales;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 订单明细数据模型（阶段 1 · 第 4 节起统一使用英文标识符）。
 */
public class Order {
    int orderId;
    String goodsName;
    String status;
    int goodsCount;
    BigDecimal unitPrice;
    // 新增：下单日期，使用标准库的 LocalDate（只表示年-月-日，不含时分秒）
    LocalDate orderDate;

    public Order(int orderId, String goodsName, String status, int goodsCount, BigDecimal unitPrice, LocalDate orderDate) {
        this.orderId = orderId;
        this.goodsName = goodsName;
        this.status = status;
        this.goodsCount = goodsCount;
        this.unitPrice = unitPrice;
        this.orderDate = orderDate;
    }
}
