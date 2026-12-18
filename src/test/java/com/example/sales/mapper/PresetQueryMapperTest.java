package com.example.sales.mapper;

import com.example.sales.entity.PresetQuery;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.test.autoconfigure.MybatisTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MyBatis 切片测试：只加载 DataSource、SQL 初始化脚本和 Mapper，不启动 Tomcat 与 Controller。
 * （@MybatisTest 默认每个测试方法结束自动回滚事务，不会互相污染数据。）
 */
@MybatisTest
@ActiveProfiles("h2")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class PresetQueryMapperTest {

    @Autowired
    private PresetQueryMapper presetQueryMapper;

    @Test
    void selectsSeededRowsAndMapsSnakeCaseToCamelCase() {
        List<PresetQuery> rows = presetQueryMapper.selectPage(false, 10, 0);

        assertEquals(2, rows.size());
        PresetQuery first = rows.get(0);
        assertNotNull(first.getId());
        assertEquals("Completed Sales by Count", first.getTitle());
        assertEquals("COMPLETED", first.getDefaultStatus());
        assertEquals("COUNT", first.getDefaultSortBy());
        assertEquals(1, first.getSortOrder());
        assertTrue(first.getIsActive());
        assertNotNull(first.getCreatedAt());
    }

    @Test
    void insertsPresetQueryAndPopulatesGeneratedId() {
        PresetQuery created = new PresetQuery();
        created.setTitle("Recent Cancelled");
        created.setDefaultStatus("CANCELLED");
        created.setDefaultSortBy("AMOUNT");
        created.setSortOrder(3);
        created.setIsActive(false);

        int affected = presetQueryMapper.insert(created);

        assertEquals(1, affected);
        assertNotNull(created.getId());

        PresetQuery loaded = presetQueryMapper.selectById(created.getId());
        assertNotNull(loaded);
        assertEquals("Recent Cancelled", loaded.getTitle());
        assertEquals("CANCELLED", loaded.getDefaultStatus());
        assertEquals("AMOUNT", loaded.getDefaultSortBy());
        assertEquals(3, loaded.getSortOrder());
        assertEquals(false, loaded.getIsActive());
    }

    @Test
    void supportsPaginationAndActiveOnlyFilter() {
        PresetQuery inactive = new PresetQuery();
        inactive.setTitle("Disabled Preset");
        inactive.setDefaultStatus("COMPLETED");
        inactive.setDefaultSortBy("COUNT");
        inactive.setSortOrder(0);
        inactive.setIsActive(false);
        presetQueryMapper.insert(inactive);

        // 共有 3 条，但启用的只有 2 条
        assertEquals(3, presetQueryMapper.countAll(false));
        assertEquals(2, presetQueryMapper.countAll(true));

        // 只要启用的，按 sort_order 排序后取第 2 页（每页 1 条，offset=1）
        List<PresetQuery> activePage2 = presetQueryMapper.selectPage(true, 1, 1);
        assertEquals(1, activePage2.size());
        assertEquals("Cancelled Sales by Amount", activePage2.get(0).getTitle());
    }

    @Test
    void updatesNonNullFieldsAndDeletesById() {
        PresetQuery existing = presetQueryMapper.selectPage(false, 10, 0).get(0);
        PresetQuery patch = new PresetQuery();
        patch.setId(existing.getId());
        patch.setTitle("Updated Title");

        assertEquals(1, presetQueryMapper.update(patch));

        PresetQuery reloaded = presetQueryMapper.selectById(existing.getId());
        assertEquals("Updated Title", reloaded.getTitle());
        // 未传的字段保留原值，不会被覆盖成 null
        assertEquals(existing.getDefaultStatus(), reloaded.getDefaultStatus());
        assertEquals(existing.getDefaultSortBy(), reloaded.getDefaultSortBy());

        assertEquals(1, presetQueryMapper.deleteById(existing.getId()));
        assertNull(presetQueryMapper.selectById(existing.getId()));
        assertEquals(0, presetQueryMapper.deleteById(999999L));
    }
}
