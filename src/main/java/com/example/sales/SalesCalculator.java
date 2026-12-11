package com.example.sales;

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

        if (!(("COUNT".equals(sortBy)) || ("AMOUNT".equals(sortBy))))
            throw new IllegalArgumentException("only can sort by COUNT or AMOUNT");

        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("End date can not be before start date.");
        }
        if (startDate.isEqual(endDate)) {
            return List.of();
        }

        Map<String, ProductSales> summaryMap = new HashMap<>();

        for (Order order : orders) {
            if (order == null || order.orderDate == null) {
                throw new IllegalArgumentException("Order and orderDate must not be null.");
            }
            if (order.goodsName == null || order.goodsName.isBlank()) {
                throw new IllegalArgumentException("Order " + order.orderId + " goodsName must not be blank.");
            }
            if (order.goodsCount < 0) {
                throw new IllegalArgumentException("Order " + order.orderId + " goodsCount must not be negative.");
            }
            if (order.unitPrice == null || order.unitPrice.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("Order " + order.orderId + " unitPrice must be greater than 0.");
            }
            if (order.orderDate.isBefore(startDate) || !order.orderDate.isBefore(endDate)) {
                continue;
            }

            if ("COMPLETED".equals(order.status)) {
                BigDecimal lineAmount = order.unitPrice.multiply(BigDecimal.valueOf(order.goodsCount));
                ProductSales summary = summaryMap.get(order.goodsName);
                if (summary == null) {
                    summary = new ProductSales(order.goodsName, 0, BigDecimal.ZERO);
                    summaryMap.put(order.goodsName, summary);
                }
                summary.totalCount += order.goodsCount;
                summary.totalAmount = summary.totalAmount.add(lineAmount);
            } else if ("CANCELLED".equals(order.status)) {
                continue;
            } else {
                throw new IllegalArgumentException("Order " + order.orderId + " has unknown status: " + order.status);
            }
        }

        List<ProductSales> result = new ArrayList<>(summaryMap.values());
        Comparator<ProductSales> comparator;
        if ("COUNT".equals(sortBy)) {
            comparator = Comparator.comparingInt((ProductSales p) -> p.totalCount)
                    .reversed()
                    .thenComparing(p -> p.goodsName);
        } else {
            // 前面已经拦过非法 sortBy，走到 else 一定是 "AMOUNT"
            // BigDecimal 是对象不是基本整数，所以用 Comparator.comparing 而不是 comparingInt
            comparator = Comparator.comparing((ProductSales p) -> p.totalAmount)
                    .reversed()
                    .thenComparing(p -> p.goodsName);
        }
        result.sort(comparator);
        return result;
    }
}
