package com.example.sales.service;

import com.example.sales.entity.Order;
import com.example.sales.entity.ProductSales;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SalesCalculatorTest {

    private static final LocalDate START_DATE = LocalDate.of(2026, 12, 1);
    private static final LocalDate END_DATE = LocalDate.of(2026, 12, 10);
    private static final LocalDate IN_RANGE_DATE = LocalDate.of(2026, 12, 5);

    @Test
    void calculatesCompletedSalesByGoodsInDateRange() {
        List<Order> orders = List.of(
                new Order(1, "Apple", "COMPLETED", 2, new BigDecimal("5.50"), LocalDate.of(2026, 12, 1)),
                new Order(2, "Banana", "COMPLETED", 4, new BigDecimal("3.20"), LocalDate.of(2026, 12, 5)),
                new Order(3, "Apple", "COMPLETED", 3, new BigDecimal("5.50"), LocalDate.of(2026, 12, 9)),
                new Order(4, "Banana", "CANCELLED", 5, new BigDecimal("3.20"), LocalDate.of(2026, 12, 6)),
                new Order(5, "Orange", "CANCELLED", 2, new BigDecimal("6.00"), LocalDate.of(2026, 12, 7))
        );

        List<ProductSales> actual = SalesCalculator.calculateCompletedSales(orders, START_DATE, END_DATE, "COUNT");

        // 第 4.2 步已启用排序，直接按 List 顺序断言（Apple 销量 5 在前，Banana 销量 4 在后）
        assertEquals(
                List.of(
                        new ProductSales("Apple", 5, new BigDecimal("27.50")),
                        new ProductSales("Banana", 4, new BigDecimal("12.80"))
                ),
                actual
        );
    }

    @Test
    void sortsByCountDescendingThenGoodsNameAscending() {
        List<Order> orders = List.of(
                new Order(1, "Banana", "COMPLETED", 5, new BigDecimal("3.20"), IN_RANGE_DATE),
                new Order(2, "Apple", "COMPLETED", 5, new BigDecimal("5.50"), IN_RANGE_DATE),
                new Order(3, "Orange", "COMPLETED", 8, new BigDecimal("3.00"), IN_RANGE_DATE),
                new Order(4, "Pear", "COMPLETED", 2, new BigDecimal("8.00"), IN_RANGE_DATE)
        );

        List<ProductSales> actual = SalesCalculator.calculateCompletedSales(orders, START_DATE, END_DATE, "COUNT");

        assertEquals(
                List.of(
                        new ProductSales("Orange", 8, new BigDecimal("24.00")),
                        new ProductSales("Apple", 5, new BigDecimal("27.50")),
                        new ProductSales("Banana", 5, new BigDecimal("16.00")),
                        new ProductSales("Pear", 2, new BigDecimal("16.00"))
                ),
                actual
        );
    }

    @Test
    void sortsByAmountDescendingThenGoodsNameAscending() {
        List<Order> orders = List.of(
                new Order(1, "Pear", "COMPLETED", 2, new BigDecimal("8.00"), IN_RANGE_DATE),
                new Order(2, "Banana", "COMPLETED", 5, new BigDecimal("3.20"), IN_RANGE_DATE),
                new Order(3, "Apple", "COMPLETED", 5, new BigDecimal("5.50"), IN_RANGE_DATE),
                new Order(4, "Orange", "COMPLETED", 8, new BigDecimal("3.00"), IN_RANGE_DATE)
        );

        List<ProductSales> actual = SalesCalculator.calculateCompletedSales(orders, START_DATE, END_DATE, "AMOUNT");

        // 金额 16.00 并列时，Banana 排在 Pear 前面
        assertEquals(
                List.of(
                        new ProductSales("Apple", 5, new BigDecimal("27.50")),
                        new ProductSales("Orange", 8, new BigDecimal("24.00")),
                        new ProductSales("Banana", 5, new BigDecimal("16.00")),
                        new ProductSales("Pear", 2, new BigDecimal("16.00"))
                ),
                actual
        );
    }

    @Test
    void rejectsInvalidOrNullSortBy() {
        assertThrows(IllegalArgumentException.class,
                () -> SalesCalculator.calculateCompletedSales(List.of(), START_DATE, END_DATE, null));
        assertThrows(IllegalArgumentException.class,
                () -> SalesCalculator.calculateCompletedSales(List.of(), START_DATE, END_DATE, "   "));
        assertThrows(IllegalArgumentException.class,
                () -> SalesCalculator.calculateCompletedSales(List.of(), START_DATE, END_DATE, "PRICE"));
        // 即便起止日期相等，非法 sortBy 也应先拦截报错
        assertThrows(IllegalArgumentException.class,
                () -> SalesCalculator.calculateCompletedSales(List.of(), START_DATE, START_DATE, "PRICE"));
    }

    @Test
    void filtersByHalfOpenDateRange() {
        List<Order> orders = List.of(
                // 早于 startDate，应排除
                new Order(1, "Apple", "COMPLETED", 1, new BigDecimal("5.50"), LocalDate.of(2026, 11, 30)),
                // 正好等于 startDate（左闭），应包含
                new Order(2, "Apple", "COMPLETED", 2, new BigDecimal("5.50"), LocalDate.of(2026, 12, 1)),
                // 正好等于 endDate（右开），应排除
                new Order(3, "Apple", "COMPLETED", 4, new BigDecimal("5.50"), LocalDate.of(2026, 12, 10)),
                // 晚于 endDate，应排除
                new Order(4, "Banana", "COMPLETED", 3, new BigDecimal("3.20"), LocalDate.of(2026, 12, 11))
        );

        List<ProductSales> actual = SalesCalculator.calculateCompletedSales(orders, START_DATE, END_DATE, "COUNT");
        assertEquals(List.of(new ProductSales("Apple", 2, new BigDecimal("11.00"))), actual);
    }

    @Test
    void returnsEmptyListWhenStartEqualsEnd() {
        List<Order> orders = List.of(
                new Order(1, "Apple", "COMPLETED", 2, new BigDecimal("5.50"), START_DATE)
        );

        assertEquals(List.of(), SalesCalculator.calculateCompletedSales(orders, START_DATE, START_DATE, "COUNT"));
    }

    @Test
    void returnsEmptyListWhenOrdersEmptyOrAllCancelled() {
        assertEquals(List.of(), SalesCalculator.calculateCompletedSales(List.of(), START_DATE, END_DATE, "COUNT"));
        assertEquals(List.of(), SalesCalculator.calculateCompletedSales(List.of(
                new Order(5, "Apple", "CANCELLED", 4, new BigDecimal("5.50"), IN_RANGE_DATE),
                new Order(6, "Banana", "CANCELLED", 2, new BigDecimal("3.20"), IN_RANGE_DATE)
        ), START_DATE, END_DATE, "COUNT"));
    }

    @Test
    void rejectsNullOrReversedDateRange() {
        assertThrows(IllegalArgumentException.class,
                () -> SalesCalculator.calculateCompletedSales(List.of(), null, END_DATE, "COUNT"));
        assertThrows(IllegalArgumentException.class,
                () -> SalesCalculator.calculateCompletedSales(List.of(), START_DATE, null, "COUNT"));
        assertThrows(IllegalArgumentException.class,
                () -> SalesCalculator.calculateCompletedSales(List.of(), END_DATE, START_DATE, "COUNT"));
    }

    @Test
    void rejectsNullOrderOrNullOrderDate() {
        assertThrows(IllegalArgumentException.class,
                () -> SalesCalculator.calculateCompletedSales(Collections.singletonList(null), START_DATE, END_DATE, "COUNT"));
        assertThrows(IllegalArgumentException.class,
                () -> SalesCalculator.calculateCompletedSales(List.of(
                        new Order(7, "Apple", "COMPLETED", 2, new BigDecimal("5.50"), null)
                ), START_DATE, END_DATE, "COUNT"));
    }

    @Test
    void rejectsNegativeCount() {
        List<Order> orders = List.of(
                new Order(8, "Apple", "COMPLETED", 4, new BigDecimal("5.50"), IN_RANGE_DATE),
                new Order(9, "Apple", "COMPLETED", -1, new BigDecimal("5.50"), IN_RANGE_DATE)
        );
        assertThrows(IllegalArgumentException.class,
                () -> SalesCalculator.calculateCompletedSales(orders, START_DATE, END_DATE, "COUNT"));
    }

    @Test
    void rejectsInvalidUnitPrice() {
        assertThrows(IllegalArgumentException.class, () -> SalesCalculator.calculateCompletedSales(List.of(
                new Order(10, "Apple", "COMPLETED", 2, null, IN_RANGE_DATE)
        ), START_DATE, END_DATE, "COUNT"));
        assertThrows(IllegalArgumentException.class, () -> SalesCalculator.calculateCompletedSales(List.of(
                new Order(11, "Apple", "COMPLETED", 2, new BigDecimal("-0.01"), IN_RANGE_DATE)
        ), START_DATE, END_DATE, "COUNT"));
        assertThrows(IllegalArgumentException.class, () -> SalesCalculator.calculateCompletedSales(List.of(
                new Order(12, "Apple", "COMPLETED", 2, BigDecimal.ZERO, IN_RANGE_DATE)
        ), START_DATE, END_DATE, "COUNT"));
        assertThrows(IllegalArgumentException.class, () -> SalesCalculator.calculateCompletedSales(List.of(
                new Order(13, "Apple", "COMPLETED", 2, new BigDecimal("0.00"), IN_RANGE_DATE)
        ), START_DATE, END_DATE, "COUNT"));
    }

    @Test
    void rejectsUnknownOrNullStatus() {
        assertThrows(IllegalArgumentException.class, () -> SalesCalculator.calculateCompletedSales(List.of(
                new Order(14, "Apple", "PENDING", 2, new BigDecimal("5.50"), IN_RANGE_DATE)
        ), START_DATE, END_DATE, "COUNT"));
        assertThrows(IllegalArgumentException.class, () -> SalesCalculator.calculateCompletedSales(List.of(
                new Order(15, "Apple", null, 2, new BigDecimal("5.50"), IN_RANGE_DATE)
        ), START_DATE, END_DATE, "COUNT"));
    }

    @Test
    void rejectsBlankOrNullGoodsName() {
        assertThrows(IllegalArgumentException.class, () -> SalesCalculator.calculateCompletedSales(List.of(
                new Order(16, "   ", "COMPLETED", 2, new BigDecimal("5.50"), IN_RANGE_DATE)
        ), START_DATE, END_DATE, "COUNT"));
        assertThrows(IllegalArgumentException.class, () -> SalesCalculator.calculateCompletedSales(List.of(
                new Order(17, null, "COMPLETED", 2, new BigDecimal("5.50"), IN_RANGE_DATE)
        ), START_DATE, END_DATE, "COUNT"));
    }

    @Test
    void rejectsNullOrderList() {
        assertThrows(IllegalArgumentException.class,
                () -> SalesCalculator.calculateCompletedSales(null, START_DATE, END_DATE, "COUNT"));
    }
}
