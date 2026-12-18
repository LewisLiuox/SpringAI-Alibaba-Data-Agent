package com.example.sales.service;

import com.example.sales.dto.ColumnMetadata;
import com.example.sales.dto.ForeignKeyMetadata;
import com.example.sales.dto.TableMetadata;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SchemaMetadataService 集成测试：验证通过 JDBC DatabaseMetaData 从真实 H2 库读取白名单表的列、主外键与样本值。
 */
@SpringBootTest
@ActiveProfiles("h2")
class SchemaMetadataServiceTest {

    @Autowired
    private SchemaMetadataService schemaMetadataService;

    @Test
    void loadsAllowedTablesWithColumnsKeysAndSamplesWhileExcludingUnlistedTables() {
        List<TableMetadata> tables = schemaMetadataService.loadAllowedTables(
                List.of("products", "orders", "order_items"));

        assertEquals(3, tables.size());
        assertEquals(List.of("products", "orders", "order_items"),
                tables.stream().map(TableMetadata::tableName).toList());

        TableMetadata products = tables.get(0);
        ColumnMetadata goodsName = findColumn(products, "goods_name");
        assertTrue(goodsName.typeName().startsWith("VARCHAR") || goodsName.typeName().contains("CHAR"));
        assertTrue(goodsName.samples().containsAll(List.of("Apple", "Banana", "Orange")));
        assertTrue(findColumn(products, "id").primaryKey());
        assertFalse(goodsName.primaryKey());

        TableMetadata orders = tables.get(1);
        ColumnMetadata status = findColumn(orders, "status");
        assertTrue(status.samples().containsAll(List.of("CANCELLED", "COMPLETED")));

        TableMetadata orderItems = tables.get(2);
        assertEquals(2, orderItems.foreignKeys().size());
        assertTrue(orderItems.foreignKeys().contains(
                new ForeignKeyMetadata("order_id", "orders", "id")));
        assertTrue(orderItems.foreignKeys().contains(
                new ForeignKeyMetadata("product_id", "products", "id")));

        String formatted = schemaMetadataService.formatPromptSchema(tables);
        System.out.println("=== Formatted Prompt Schema ===\n" + formatted);
        assertTrue(formatted.contains("Table: products"));
        assertTrue(formatted.contains("id INTEGER (PK)"));
        assertTrue(formatted.contains("goods_name"));
        assertTrue(formatted.contains("[samples: Apple, Banana, Orange]"));
        assertTrue(formatted.contains("[samples: CANCELLED, COMPLETED]"));
        assertTrue(formatted.contains("order_items.order_id -> orders.id"));
        assertTrue(formatted.contains("order_items.product_id -> products.id"));
        assertFalse(formatted.contains("preset_query"));
    }

    @Test
    void rejectsEmptyAllowlistOrMissingTable() {
        assertThrows(IllegalArgumentException.class,
                () -> schemaMetadataService.loadAllowedTables(List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> schemaMetadataService.loadAllowedTables(List.of("non_existent_table")));
        assertThrows(IllegalArgumentException.class,
                () -> schemaMetadataService.formatPromptSchema(List.of()));
    }

    private static ColumnMetadata findColumn(TableMetadata table, String columnName) {
        for (ColumnMetadata column : table.columns()) {
            if (columnName.equals(column.name())) {
                return column;
            }
        }
        throw new AssertionError("Column not found: " + columnName);
    }
}
