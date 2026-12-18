package com.example.sales.service;

import com.example.sales.entity.PresetQuery;
import com.example.sales.exception.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PresetQueryService 集成测试：验证业务校验、默认值补全、404 异常以及 @Transactional 批量回滚。
 * 注意：测试类上故意不加 @Transactional，才能真实验证 Service 自己的事务提交与回滚效果。
 */
@SpringBootTest
@ActiveProfiles("h2")
class PresetQueryServiceTest {

    @Autowired
    private PresetQueryService presetQueryService;

    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void resetDatabase() {
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator(
                new ClassPathResource("sql/h2/schema-h2.sql"),
                new ClassPathResource("sql/h2/data-h2.sql"));
        populator.execute(dataSource);
    }

    @Test
    void createsWithDefaultsAndRejectsInvalidArguments() {
        PresetQuery input = new PresetQuery();
        input.setTitle("  Top Completed  ");
        input.setDefaultStatus("COMPLETED");
        input.setDefaultSortBy("COUNT");

        PresetQuery created = presetQueryService.create(input);
        assertEquals("Top Completed", created.getTitle());
        assertEquals(0, created.getSortOrder());
        assertTrue(created.getIsActive());

        PresetQuery invalidTitle = new PresetQuery();
        invalidTitle.setTitle("   ");
        invalidTitle.setDefaultStatus("COMPLETED");
        invalidTitle.setDefaultSortBy("COUNT");
        assertThrows(IllegalArgumentException.class, () -> presetQueryService.create(invalidTitle));

        PresetQuery invalidSortBy = new PresetQuery();
        invalidSortBy.setTitle("Bad Sort");
        invalidSortBy.setDefaultStatus("COMPLETED");
        invalidSortBy.setDefaultSortBy("PRICE");
        assertThrows(IllegalArgumentException.class, () -> presetQueryService.create(invalidSortBy));
    }

    @Test
    void deletesExistingPresetAndThrowsNotFoundWhenMissing() {
        List<PresetQuery> initial = presetQueryService.list(false, 1, 10);
        Long firstId = initial.get(0).getId();

        presetQueryService.delete(firstId);

        assertEquals(1, presetQueryService.count(false));
        assertThrows(ResourceNotFoundException.class, () -> presetQueryService.getById(firstId));
        assertThrows(ResourceNotFoundException.class, () -> presetQueryService.delete(999999L));
    }

    @Test
    void replaceAllCommitsAllWhenValidAndRollsBackAllWhenAnyItemFails() {
        PresetQuery validFirst = new PresetQuery();
        validFirst.setTitle("New Preset 1");
        validFirst.setDefaultStatus("COMPLETED");
        validFirst.setDefaultSortBy("COUNT");

        PresetQuery invalidSecond = new PresetQuery();
        invalidSecond.setTitle("Invalid Preset 2");
        invalidSecond.setDefaultStatus("COMPLETED");
        invalidSecond.setDefaultSortBy("PRICE");

        // 第 2 条校验失败抛异常，整个 replaceAll 必须回滚：旧的 2 条种子数据应完整保留
        assertThrows(IllegalArgumentException.class,
                () -> presetQueryService.replaceAll(List.of(validFirst, invalidSecond)));

        List<PresetQuery> afterRollback = presetQueryService.list(false, 1, 10);
        assertEquals(2, afterRollback.size());
        assertEquals("Completed Sales by Count", afterRollback.get(0).getTitle());
        assertEquals("Cancelled Sales by Amount", afterRollback.get(1).getTitle());

        // 换成两条都合法的新预设，应清空旧数据并提交新数据
        PresetQuery validSecond = new PresetQuery();
        validSecond.setTitle("New Preset 2");
        validSecond.setDefaultStatus("CANCELLED");
        validSecond.setDefaultSortBy("AMOUNT");
        validSecond.setSortOrder(2);

        List<PresetQuery> replaced = presetQueryService.replaceAll(List.of(validFirst, validSecond));
        assertEquals(2, replaced.size());
        assertEquals("New Preset 1", replaced.get(0).getTitle());
        assertEquals("New Preset 2", replaced.get(1).getTitle());
    }
}
