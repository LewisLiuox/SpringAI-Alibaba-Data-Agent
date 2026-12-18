package com.example.sales.dto;

import java.util.List;

/**
 * 单张业务表的结构元数据：包含规范化后的表名、列列表与外键关联列表。
 */
public record TableMetadata(
        String tableName,
        List<ColumnMetadata> columns,
        List<ForeignKeyMetadata> foreignKeys
) {
}
