package com.example.sales.service;

import com.example.sales.entity.PresetQuery;
import com.example.sales.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实 MySQL 8 + Redis 3.0.504 双引擎缓存集成测试（显式指定 -Dtest=PresetQueryRedisIntegrationIT 运行）：
 * 验证 JSON 缓存写入与 TTL、空值防穿透哨兵、更新先改库再删缓存、删除失效及清理收尾。
 */
@SpringBootTest
@ActiveProfiles({"mysql", "redis"})
class PresetQueryRedisIntegrationIT {

    @Autowired
    private PresetQueryService presetQueryService;

    @Autowired
    private PresetQueryCache presetQueryCache;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Test
    void verifiesRealRedisCachingNullSentinelAndCacheAsideEvictionWithMysql8() {
        // 清理测试前可能残留的旧键
        presetQueryCache.evictAll();

        // 1. 读库里已有的 id=1，验证回填 JSON 与 ~300s TTL
        PresetQuery firstRead = presetQueryService.getById(1L);
        assertEquals("Completed Sales by Count", firstRead.getTitle());

        String cachedJson = stringRedisTemplate.opsForValue().get(PresetQueryCache.keyFor(1L));
        Long valueTtl = stringRedisTemplate.getExpire(PresetQueryCache.keyFor(1L), TimeUnit.SECONDS);
        System.out.println(">>> Redis key=" + PresetQueryCache.keyFor(1L) + ", ttl=" + valueTtl + "s, val=" + cachedJson);
        assertNotNull(cachedJson);
        assertTrue(cachedJson.contains("Completed Sales by Count"));
        assertTrue(valueTtl != null && valueTtl > 250 && valueTtl <= 300);

        // 第二次读取应直接命中 Redis（返回一致数据）
        PresetQuery secondRead = presetQueryService.getById(1L);
        assertEquals(firstRead.getTitle(), secondRead.getTitle());

        // 2. 防缓存穿透：查不存在的 id=999999，应写入 "__NULL__" 哨兵且带 ~30s 短 TTL
        Long missingId = 999999L;
        assertThrows(ResourceNotFoundException.class, () -> presetQueryService.getById(missingId));

        String nullVal = stringRedisTemplate.opsForValue().get(PresetQueryCache.keyFor(missingId));
        Long nullTtl = stringRedisTemplate.getExpire(PresetQueryCache.keyFor(missingId), TimeUnit.SECONDS);
        System.out.println(">>> Redis null-marker key=" + PresetQueryCache.keyFor(missingId)
                + ", ttl=" + nullTtl + "s, val=" + nullVal);
        assertEquals(PresetQueryCache.NULL_MARKER, nullVal);
        assertTrue(nullTtl != null && nullTtl > 10 && nullTtl <= 30);

        // 3. 写一致性（先更库再删缓存）：新建临时预设 -> 读入缓存 -> 更新标题 -> 缓存更新为新值 -> 删除同时清缓存
        PresetQuery draft = new PresetQuery();
        draft.setTitle("Redis Temp Draft");
        draft.setDefaultStatus("COMPLETED");
        draft.setDefaultSortBy("COUNT");
        draft.setSortOrder(88);
        draft.setIsActive(true);

        PresetQuery created = presetQueryService.create(draft);
        Long tempId = created.getId();
        try {
            presetQueryService.getById(tempId);
            assertTrue(Boolean.TRUE.equals(stringRedisTemplate.hasKey(PresetQueryCache.keyFor(tempId))));

            PresetQuery patch = new PresetQuery();
            patch.setTitle("Redis Temp Updated");
            PresetQuery updated = presetQueryService.update(tempId, patch);
            assertEquals("Redis Temp Updated", updated.getTitle());

            String refreshedJson = stringRedisTemplate.opsForValue().get(PresetQueryCache.keyFor(tempId));
            assertNotNull(refreshedJson);
            assertTrue(refreshedJson.contains("Redis Temp Updated"));
        } finally {
            presetQueryService.delete(tempId);
            assertFalse(Boolean.TRUE.equals(stringRedisTemplate.hasKey(PresetQueryCache.keyFor(tempId))));
            presetQueryCache.evictAll();
            assertFalse(Boolean.TRUE.equals(stringRedisTemplate.hasKey(PresetQueryCache.keyFor(1L))));
            assertFalse(Boolean.TRUE.equals(stringRedisTemplate.hasKey(PresetQueryCache.keyFor(missingId))));
        }
    }
}
