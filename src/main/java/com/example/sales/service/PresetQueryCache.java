package com.example.sales.service;

import com.example.sales.entity.PresetQuery;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

/**
 * 预设查询 Redis 缓存组件：
 * 使用 JSON 字符串存储（便于在 redis-cli 直接查看），支持 TTL、空值哨兵防穿透、
 * SCAN 安全批量失效，以及 Redis 异常时降级回源不拖垮业务接口。
 */
@Service
@ConditionalOnProperty(name = "sales.cache.enabled", havingValue = "true")
public class PresetQueryCache {

    private static final Logger log = LoggerFactory.getLogger(PresetQueryCache.class);

    static final String KEY_PREFIX = "sales:preset:id:";
    static final String NULL_MARKER = "__NULL__";
    static final Duration VALUE_TTL = Duration.ofMinutes(5);
    static final Duration NULL_TTL = Duration.ofSeconds(30);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public PresetQueryCache(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * 缓存读取结果三态：命中真实对象 / 命中防穿透空值哨兵 / 未命中（或 Redis 异常降级）。
     */
    public enum LookupStatus {
        HIT,
        NULL_MARKER,
        MISS
    }

    public record CacheLookup(LookupStatus status, PresetQuery value) {
        public static CacheLookup hit(PresetQuery value) {
            return new CacheLookup(LookupStatus.HIT, value);
        }

        public static CacheLookup nullMarker() {
            return new CacheLookup(LookupStatus.NULL_MARKER, null);
        }

        public static CacheLookup miss() {
            return new CacheLookup(LookupStatus.MISS, null);
        }
    }

    public static String keyFor(Long id) {
        return KEY_PREFIX + id;
    }

    public CacheLookup get(Long id) {
        String key = keyFor(id);
        try {
            String raw = redisTemplate.opsForValue().get(key);
            if (raw == null) {
                return CacheLookup.miss();
            }
            if (NULL_MARKER.equals(raw)) {
                return CacheLookup.nullMarker();
            }
            PresetQuery value = objectMapper.readValue(raw, PresetQuery.class);
            return CacheLookup.hit(value);
        } catch (DataAccessException | JsonProcessingException e) {
            log.warn("Redis read failed for key={}, degrading to DB fallback: {}", key, e.getMessage());
            return CacheLookup.miss();
        }
    }

    public void put(PresetQuery value) {
        if (value == null || value.getId() == null) {
            return;
        }
        String key = keyFor(value.getId());
        try {
            String json = objectMapper.writeValueAsString(value);
            redisTemplate.opsForValue().set(key, json, VALUE_TTL);
        } catch (DataAccessException | JsonProcessingException e) {
            log.warn("Redis write failed for key={}, continuing without cache: {}", key, e.getMessage());
        }
    }

    public void putNull(Long id) {
        if (id == null) {
            return;
        }
        String key = keyFor(id);
        try {
            redisTemplate.opsForValue().set(key, NULL_MARKER, NULL_TTL);
        } catch (DataAccessException e) {
            log.warn("Redis null-marker write failed for key={}: {}", key, e.getMessage());
        }
    }

    public void evict(Long id) {
        if (id == null) {
            return;
        }
        String key = keyFor(id);
        try {
            redisTemplate.delete(key);
        } catch (DataAccessException e) {
            log.warn("Redis evict failed for key={}: {}", key, e.getMessage());
        }
    }

    /**
     * 使用 SCAN 分批扫描并删除所有预设查询缓存键（避免生产环境中 KEYS * 阻塞单线程事件循环）。
     */
    public void evictAll() {
        try {
            Set<String> keysToDelete = redisTemplate.execute((RedisConnection connection) -> {
                Set<String> keys = new HashSet<>();
                ScanOptions options = ScanOptions.scanOptions()
                        .match(KEY_PREFIX + "*")
                        .count(100)
                        .build();
                try (Cursor<byte[]> cursor = connection.keyCommands().scan(options)) {
                    while (cursor.hasNext()) {
                        keys.add(new String(cursor.next(), StandardCharsets.UTF_8));
                    }
                }
                return keys;
            });
            if (keysToDelete != null && !keysToDelete.isEmpty()) {
                redisTemplate.delete(keysToDelete);
            }
        } catch (DataAccessException e) {
            log.warn("Redis evictAll failed: {}", e.getMessage());
        }
    }
}
