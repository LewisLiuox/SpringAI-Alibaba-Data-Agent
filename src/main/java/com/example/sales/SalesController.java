package com.example.sales;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 销量统计 HTTP 接口控制器：负责接收请求参数、调用 SalesRepository 并返回 JSON DTO。
 */
@RestController
@RequestMapping("/api/sales")
public class SalesController {

    private final SalesRepository salesRepository;

    public SalesController(SalesRepository salesRepository) {
        this.salesRepository = salesRepository;
    }

    @GetMapping
    public List<ProductSalesResponse> getSales(
            @RequestParam LocalDate startDate,
            @RequestParam LocalDate endDate,
            @RequestParam(defaultValue = "COMPLETED") String status,
            @RequestParam(defaultValue = "COUNT") String sortBy) {
        List<ProductSales> summaries = salesRepository.findSalesByStatus(status, startDate, endDate, sortBy);
        List<ProductSalesResponse> responses = new ArrayList<>();
        for (ProductSales summary : summaries) {
            responses.add(ProductSalesResponse.from(summary));
        }
        return responses;
    }
}
