package com.example.sales.dto;

import java.util.List;
import java.util.Map;

/**
 * 动态 SQL 查询结果的通用表格容器：
 * columns 按顺序保存列名/别名，rows 按行保存 "列名 -> 单元格值"（每行使用 LinkedHashMap 保持列顺序）。
 */
public record SqlQueryResult(
        List<String> columns,
        List<Map<String, Object>> rows
) {
}
