package com.example.sales.dto;

/**
 * 数据库外键关联描述：当前表的 columnName 指向 referencedTable.referencedColumn。
 */
public record ForeignKeyMetadata(
        String columnName,
        String referencedTable,
        String referencedColumn
) {
}
