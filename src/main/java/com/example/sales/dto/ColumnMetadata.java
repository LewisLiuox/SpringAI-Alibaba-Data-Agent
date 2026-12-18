package com.example.sales.dto;

import java.util.List;

/**
 * 数据库单列的元数据描述：列名、类型、是否可空、是否主键与样本值列表。
 */
public record ColumnMetadata(
        String name,
        String typeName,
        boolean nullable,
        boolean primaryKey,
        List<String> samples
) {
}
