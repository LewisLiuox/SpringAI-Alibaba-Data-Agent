package com.example.sales.service;

import com.example.sales.entity.ProductSales;
import com.example.sales.repository.SalesRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * 销量统计业务服务层：承接 Controller 的请求，编排业务规则后调用 SalesRepository 查询数据。
 */
@Service
public class SalesService {

    private static final long MAX_RANGE_DAYS = 90;

    private final SalesRepository salesRepository;

    public SalesService(SalesRepository salesRepository) {
        this.salesRepository = salesRepository;
    }

    public List<ProductSales> getSales(String status, LocalDate startDate, LocalDate endDate, String sortBy) {
        if (startDate == null || endDate == null) {
            throw new IllegalArgumentException("startDate and endDate must not be null.");
        }

        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("endDate must not be before startDate.");
        }

        if (ChronoUnit.DAYS.between(startDate, endDate) > MAX_RANGE_DAYS) {
            throw new IllegalArgumentException("date range must not exceed 90 days.");
        }
        return salesRepository.findSalesByStatus(status, startDate, endDate, sortBy);
    }
}
