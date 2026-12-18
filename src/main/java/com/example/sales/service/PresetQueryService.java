package com.example.sales.service;

import com.example.sales.entity.PresetQuery;
import com.example.sales.exception.ResourceNotFoundException;
import com.example.sales.mapper.PresetQueryMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 预设查询业务服务层：负责参数校验、默认值补全、404 判定及批量重置事务边界。
 */
@Service
public class PresetQueryService {

    private final PresetQueryMapper presetQueryMapper;

    public PresetQueryService(PresetQueryMapper presetQueryMapper) {
        this.presetQueryMapper = presetQueryMapper;
    }

    public List<PresetQuery> list(boolean activeOnly, int page, int size) {
        if (page < 1) {
            throw new IllegalArgumentException("page must be at least 1.");
        }
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("size must be between 1 and 100.");
        }
        int offset = (page - 1) * size;
        return presetQueryMapper.selectPage(activeOnly, size, offset);
    }

    public long count(boolean activeOnly) {
        return presetQueryMapper.countAll(activeOnly);
    }

    public PresetQuery getById(Long id) {
        if (id == null) {
            throw new IllegalArgumentException("id must not be null.");
        }
        PresetQuery found = presetQueryMapper.selectById(id);
        if (found == null) {
            throw new ResourceNotFoundException("Preset query not found: " + id);
        }
        return found;
    }

    public PresetQuery create(PresetQuery input) {
        if (input == null) {
            throw new IllegalArgumentException("preset query must not be null.");
        }
        PresetQuery toInsert = new PresetQuery();
        toInsert.setTitle(validateTitle(input.getTitle()));
        toInsert.setDefaultStatus(validateStatus(input.getDefaultStatus()));
        toInsert.setDefaultSortBy(validateSortBy(input.getDefaultSortBy()));
        toInsert.setSortOrder(validateSortOrder(input.getSortOrder() == null ? 0 : input.getSortOrder()));
        toInsert.setIsActive(input.getIsActive() == null ? Boolean.TRUE : input.getIsActive());

        presetQueryMapper.insert(toInsert);
        return presetQueryMapper.selectById(toInsert.getId());
    }

    public PresetQuery update(Long id, PresetQuery patch) {
        if (id == null || patch == null) {
            throw new IllegalArgumentException("id and update payload must not be null.");
        }
        PresetQuery toUpdate = new PresetQuery();
        toUpdate.setId(id);
        if (patch.getTitle() != null) {
            toUpdate.setTitle(validateTitle(patch.getTitle()));
        }
        if (patch.getDefaultStatus() != null) {
            toUpdate.setDefaultStatus(validateStatus(patch.getDefaultStatus()));
        }
        if (patch.getDefaultSortBy() != null) {
            toUpdate.setDefaultSortBy(validateSortBy(patch.getDefaultSortBy()));
        }
        if (patch.getSortOrder() != null) {
            toUpdate.setSortOrder(validateSortOrder(patch.getSortOrder()));
        }
        if (patch.getIsActive() != null) {
            toUpdate.setIsActive(patch.getIsActive());
        }

        int updated = presetQueryMapper.update(toUpdate);
        if (updated == 0) {
            throw new ResourceNotFoundException("Preset query not found: " + id);
        }
        return getById(id);
    }

    public void delete(Long id) {
        if (id == null) {
            throw new IllegalArgumentException("id must not be null.");
        }
        int deleted = presetQueryMapper.deleteById(id);
        if (deleted == 0) {
            throw new ResourceNotFoundException("Preset query not found: " + id);
        }
    }

    @Transactional
    public List<PresetQuery> replaceAll(List<PresetQuery> items) {
        if (items == null) {
            throw new IllegalArgumentException("items must not be null.");
        }
        presetQueryMapper.deleteAll();
        List<PresetQuery> saved = new ArrayList<>();
        for (PresetQuery item : items) {
            saved.add(create(item));
        }
        return saved;
    }

    private static String validateTitle(String title) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("title must not be blank.");
        }
        String trimmed = title.trim();
        if (trimmed.length() > 200) {
            throw new IllegalArgumentException("title length must not exceed 200.");
        }
        return trimmed;
    }

    private static String validateStatus(String status) {
        if (!"COMPLETED".equals(status) && !"CANCELLED".equals(status)) {
            throw new IllegalArgumentException("defaultStatus must be COMPLETED or CANCELLED.");
        }
        return status;
    }

    private static String validateSortBy(String sortBy) {
        if (!"COUNT".equals(sortBy) && !"AMOUNT".equals(sortBy)) {
            throw new IllegalArgumentException("defaultSortBy must be COUNT or AMOUNT.");
        }
        return sortBy;
    }

    private static int validateSortOrder(int sortOrder) {
        if (sortOrder < 0) {
            throw new IllegalArgumentException("sortOrder must not be negative.");
        }
        return sortOrder;
    }
}
