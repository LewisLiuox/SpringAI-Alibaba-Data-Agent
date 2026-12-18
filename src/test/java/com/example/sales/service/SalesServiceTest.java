package com.example.sales.service;

import com.example.sales.entity.ProductSales;
import com.example.sales.repository.SalesRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * SalesService 纯单元测试：用内存桩对象替代真实数据库，验证 90 天跨度限制等业务校验发生在查库之前。
 */
class SalesServiceTest {

    @Test
    void allowsRangeUpToNinetyDaysAndDelegatesToRepository() {
        RecordingSalesRepository repository = new RecordingSalesRepository();
        SalesService salesService = new SalesService(repository);

        List<ProductSales> expected = List.of(new ProductSales("Apple", 2, new BigDecimal("11.00")));
        repository.nextResult = expected;

        // 2026-01-01 到 2026-04-01 相差刚好 90 天，应允许查询并调用 Repository
        List<ProductSales> actual = salesService.getSales(
                "COMPLETED",
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 4, 1),
                "COUNT");

        assertEquals(expected, actual);
        assertEquals(1, repository.calls);
    }

    @Test
    void rejectsNullReversedAndOverNinetyDaysWithoutCallingRepository() {
        RecordingSalesRepository repository = new RecordingSalesRepository();
        SalesService salesService = new SalesService(repository);

        IllegalArgumentException nullStart = assertThrows(
                IllegalArgumentException.class,
                () -> salesService.getSales("COMPLETED", null, LocalDate.of(2026, 1, 10), "COUNT"));
        assertEquals("startDate and endDate must not be null.", nullStart.getMessage());

        IllegalArgumentException reversed = assertThrows(
                IllegalArgumentException.class,
                () -> salesService.getSales("COMPLETED", LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 1), "COUNT"));
        assertEquals("endDate must not be before startDate.", reversed.getMessage());

        // 2026-01-01 到 2026-04-02 相差 91 天，应被 Service 直接拒绝且不触达数据库
        IllegalArgumentException overLimit = assertThrows(
                IllegalArgumentException.class,
                () -> salesService.getSales("COMPLETED", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 4, 2), "COUNT"));
        assertEquals("date range must not exceed 90 days.", overLimit.getMessage());

        assertEquals(0, repository.calls);
    }

    private static class RecordingSalesRepository implements SalesRepository {

        private int calls;
        private List<ProductSales> nextResult = List.of();

        @Override
        public List<ProductSales> findCompletedSales(LocalDate startDate, LocalDate endDate, String sortBy) {
            return findSalesByStatus("COMPLETED", startDate, endDate, sortBy);
        }

        @Override
        public List<ProductSales> findSalesByStatus(String status, LocalDate startDate, LocalDate endDate, String sortBy) {
            calls++;
            return nextResult;
        }
    }
}
