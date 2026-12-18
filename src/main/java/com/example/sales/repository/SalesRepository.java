package com.example.sales.repository;

import com.example.sales.entity.ProductSales;

import java.time.LocalDate;
import java.util.List;

/**
 * 销量统计查询接口：只约定“查什么、返回什么”，不绑定底层是内存、H2、MySQL 还是 MyBatis。
 */
public interface SalesRepository {

    /**
     * 查询 [startDate, endDate) 内已完成订单的各商品销量与销售额，并按 sortBy 排序。
     */
    List<ProductSales> findCompletedSales(LocalDate startDate, LocalDate endDate, String sortBy);

    /**
     * 按指定订单状态查询 [startDate, endDate) 内的各商品销量与销售额，并按 sortBy 排序。
     */
    List<ProductSales> findSalesByStatus(String status, LocalDate startDate, LocalDate endDate, String sortBy);
}
