package com.example.sales.service;

import com.example.sales.entity.Order;
import com.example.sales.entity.ProductSales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SalesCalculator {

    public static void main(String[] args) {
        List<Order> orders = List.of(
                new Order(1, "Apple", "COMPLETED", 2, new BigDecimal("5.50"), LocalDate.of(2026, 12, 1)),
                new Order(2, "Banana", "COMPLETED", 4, new BigDecimal("3.20"), LocalDate.of(2026, 12, 5)),
                new Order(3, "Apple", "COMPLETED", 3, new BigDecimal("5.50"), LocalDate.of(2026, 12, 9)),
                new Order(4, "Banana", "CANCELLED", 5, new BigDecimal("3.20"), LocalDate.of(2026, 12, 6)),
                new Order(5, "Orange", "COMPLETED", 1, new BigDecimal("6.00"), LocalDate.of(2026, 12, 10)));

        LocalDate startDate = LocalDate.of(2026, 12, 1);
        LocalDate endDate = LocalDate.of(2026, 12, 10);
        System.out.println("Sorted by COUNT: " + calculateCompletedSales(orders, startDate, endDate, "COUNT"));
        System.out.println("Sorted by AMOUNT: " + calculateCompletedSales(orders, startDate, endDate, "AMOUNT"));
    }

    /**
     * 统计 [startDate, endDate) 时间段内已完成订单的各商品销量与销售额，并按 sortBy 排序。
     */
    public static List<ProductSales> calculateCompletedSales(
            List<Order> orders,
            LocalDate startDate,
            LocalDate endDate,
            String sortBy) {
        if (orders == null || startDate == null || endDate == null) {
            throw new IllegalArgumentException("orders, startDate, and endDate must not be null.");
        }

        if (!(("COUNT".equals(sortBy)) || ("AMOUNT".equals(sortBy)))) {
            throw new IllegalArgumentException("only can sort by COUNT or AMOUNT");
        }

        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("End date can not be before start date.");
        }
        if (startDate.isEqual(endDate)) {
            return List.of();
        }

        Map<String, ProductSales> summaryMap = new HashMap<>();

        for (Order order : orders) {
            if (order == null || order.getOrderDate() == null) {
                throw new IllegalArgumentException("Order and orderDate must not be null.");
            }
            if (order.getGoodsName() == null || order.getGoodsName().isBlank()) {
                throw new IllegalArgumentException("Order " + order.getOrderId() + " goodsName must not be blank.");
            }
            if (order.getGoodsCount() < 0) {
                throw new IllegalArgumentException("Order " + order.getOrderId() + " goodsCount must not be negative.");
            }
            if (order.getUnitPrice() == null || order.getUnitPrice().compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("Order " + order.getOrderId() + " unitPrice must be greater than 0.");
            }
            if (order.getOrderDate().isBefore(startDate) || !order.getOrderDate().isBefore(endDate)) {
                continue;
            }

            if ("COMPLETED".equals(order.getStatus())) {
                BigDecimal lineAmount = order.getUnitPrice().multiply(BigDecimal.valueOf(order.getGoodsCount()));
                ProductSales summary = summaryMap.get(order.getGoodsName());
                if (summary == null) {
                    summary = new ProductSales(order.getGoodsName(), 0, BigDecimal.ZERO);
                    summaryMap.put(order.getGoodsName(), summary);
                }
                summary.setTotalCount(summary.getTotalCount() + order.getGoodsCount());
                summary.setTotalAmount(summary.getTotalAmount().add(lineAmount));
            } else if ("CANCELLED".equals(order.getStatus())) {
                continue;
            } else {
                throw new IllegalArgumentException(
                        "Order " + order.getOrderId() + " has unknown status: " + order.getStatus());
            }
        }

        List<ProductSales> result = new ArrayList<>(summaryMap.values());
        Comparator<ProductSales> comparator;
        if ("COUNT".equals(sortBy)) {
            comparator = Comparator.comparingInt(ProductSales::getTotalCount)
                    .reversed()
                    .thenComparing(ProductSales::getGoodsName);
        } else {
            // 前面已经拦过非法 sortBy，走到 else 一定是 "AMOUNT"
            // BigDecimal 是对象不是基本整数，所以用 Comparator.comparing 而不是 comparingInt
            comparator = Comparator.comparing(ProductSales::getTotalAmount)
                    .reversed()
                    .thenComparing(ProductSales::getGoodsName);
        }
        result.sort(comparator);
        return result;
    }
}
