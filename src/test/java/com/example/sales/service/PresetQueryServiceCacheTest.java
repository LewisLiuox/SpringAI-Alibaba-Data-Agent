package com.example.sales.service;

import com.example.sales.entity.PresetQuery;
import com.example.sales.exception.ResourceNotFoundException;
import com.example.sales.mapper.PresetQueryMapper;
import com.example.sales.service.PresetQueryCache.CacheLookup;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 离线验证 Cache-Aside 核心路径与降级边界（不依赖真实 Redis 服务）：
 * 1) 命中与空值哨兵不重复打数据库；2) 更新/删除/重置正确清理缓存；3) Redis 超时异常降级回源不报错。
 */
class PresetQueryServiceCacheTest {

    @Test
    void cacheAsideHitsAndNullMarkerPreventRepeatedDbQueries() {
        PresetQueryMapper mapper = mock(PresetQueryMapper.class);
        PresetQueryCache cache = mock(PresetQueryCache.class);
        PresetQueryService service = new PresetQueryService(mapper, cache);

        PresetQuery sample = preset(1L, "Completed Sales");
        when(cache.get(1L))
                .thenReturn(CacheLookup.miss())
                .thenReturn(CacheLookup.hit(sample));
        when(mapper.selectById(1L)).thenReturn(sample);

        assertEquals("Completed Sales", service.getById(1L).getTitle());
        assertEquals("Completed Sales", service.getById(1L).getTitle());
        verify(mapper, times(1)).selectById(1L);
        verify(cache, times(1)).put(sample);

        // 连续两次查不存在的 ID：第一次写空值哨兵，第二次直接命中哨兵抛 404，不再查库
        when(cache.get(9999L))
                .thenReturn(CacheLookup.miss())
                .thenReturn(CacheLookup.nullMarker());
        when(mapper.selectById(9999L)).thenReturn(null);

        assertThrows(ResourceNotFoundException.class, () -> service.getById(9999L));
        assertThrows(ResourceNotFoundException.class, () -> service.getById(9999L));
        verify(mapper, times(1)).selectById(9999L);
        verify(cache, times(1)).putNull(9999L);
    }

    @Test
    void writeOperationsEvictCacheAndFallbackWorksWhenRedisTimesOut() {
        PresetQueryMapper mapper = mock(PresetQueryMapper.class);
        PresetQueryCache cache = mock(PresetQueryCache.class);
        PresetQueryService service = new PresetQueryService(mapper, cache);

        PresetQuery updatedRow = preset(2L, "Updated Title");
        when(mapper.update(org.mockito.ArgumentMatchers.any())).thenReturn(1);
        when(cache.get(2L)).thenReturn(CacheLookup.miss());
        when(mapper.selectById(2L)).thenReturn(updatedRow);

        PresetQuery patch = new PresetQuery();
        patch.setTitle("Updated Title");
        PresetQuery result = service.update(2L, patch);
        assertEquals("Updated Title", result.getTitle());
        verify(cache, times(1)).evict(2L);

        when(mapper.deleteById(2L)).thenReturn(1);
        service.delete(2L);
        verify(cache, times(2)).evict(2L);

        PresetQuery item = preset(null, "Fresh");
        service.replaceAll(List.of(item));
        verify(cache, times(1)).evictAll();

        // 验证真实 PresetQueryCache 在 Redis 超时异常时自动降级回源数据库
        StringRedisTemplate brokenTemplate = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(brokenTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("sales:preset:id:3")).thenThrow(new QueryTimeoutException("Redis timed out"));

        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        PresetQueryCache realCacheWithTimeout = new PresetQueryCache(brokenTemplate, objectMapper);
        PresetQueryService degradedService = new PresetQueryService(mapper, realCacheWithTimeout);
        when(mapper.selectById(3L)).thenReturn(preset(3L, "Fallback Row"));

        assertEquals("Fallback Row", degradedService.getById(3L).getTitle());
    }

    private static PresetQuery preset(Long id, String title) {
        PresetQuery row = new PresetQuery();
        row.setId(id);
        row.setTitle(title);
        row.setDefaultStatus("COMPLETED");
        row.setDefaultSortBy("COUNT");
        row.setSortOrder(1);
        row.setIsActive(true);
        return row;
    }
}
