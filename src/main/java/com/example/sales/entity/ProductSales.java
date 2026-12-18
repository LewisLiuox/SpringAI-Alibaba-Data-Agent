package com.example.sales.entity;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * 商品销量与销售额的汇总内部模型（拆包后提供 public getter，供 service 与 dto 跨包读取）。
 */
public class ProductSales {

    private final String goodsName;
    private int totalCount;
    private BigDecimal totalAmount;

    public ProductSales(String goodsName, int totalCount, BigDecimal totalAmount) {
        this.goodsName = goodsName;
        this.totalCount = totalCount;
        this.totalAmount = totalAmount;
    }

    public String getGoodsName() {
        return goodsName;
    }

    public int getTotalCount() {
        return totalCount;
    }

    public void setTotalCount(int totalCount) {
        this.totalCount = totalCount;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public void setTotalAmount(BigDecimal totalAmount) {
        this.totalAmount = totalAmount;
    }

    @Override
    public String toString() {
        return "ProductSales{"
                + "goodsName='" + goodsName + '\''
                + ", totalCount=" + totalCount
                + ", totalAmount=" + totalAmount
                + '}';
    }

    // JUnit 的 assertEquals 和 Set 比对需要通过 equals / hashCode 判断两个对象内容是否相等
    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof ProductSales other)) {
            return false;
        }
        boolean sameAmount = (totalAmount == null && other.totalAmount == null)
                || (totalAmount != null && other.totalAmount != null && totalAmount.compareTo(other.totalAmount) == 0);
        return totalCount == other.totalCount
                && Objects.equals(goodsName, other.goodsName)
                && sameAmount;
    }

    @Override
    public int hashCode() {
        BigDecimal normalizedAmount = totalAmount == null ? null : totalAmount.stripTrailingZeros();
        return Objects.hash(goodsName, totalCount, normalizedAmount);
    }
}
