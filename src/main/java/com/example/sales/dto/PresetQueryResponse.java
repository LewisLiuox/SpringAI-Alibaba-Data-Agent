package com.example.sales.dto;

import com.example.sales.entity.PresetQuery;

import java.time.LocalDateTime;

/**
 * 对外返回的单条预设查询只读 JSON DTO。
 */
public class PresetQueryResponse {

    private final Long id;
    private final String title;
    private final String defaultStatus;
    private final String defaultSortBy;
    private final Integer sortOrder;
    private final Boolean isActive;
    private final LocalDateTime createdAt;
    private final LocalDateTime updatedAt;

    public PresetQueryResponse(
            Long id,
            String title,
            String defaultStatus,
            String defaultSortBy,
            Integer sortOrder,
            Boolean isActive,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
        this.id = id;
        this.title = title;
        this.defaultStatus = defaultStatus;
        this.defaultSortBy = defaultSortBy;
        this.sortOrder = sortOrder;
        this.isActive = isActive;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public static PresetQueryResponse from(PresetQuery entity) {
        return new PresetQueryResponse(
                entity.getId(),
                entity.getTitle(),
                entity.getDefaultStatus(),
                entity.getDefaultSortBy(),
                entity.getSortOrder(),
                entity.getIsActive(),
                entity.getCreatedAt(),
                entity.getUpdatedAt());
    }

    public Long getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getDefaultStatus() {
        return defaultStatus;
    }

    public String getDefaultSortBy() {
        return defaultSortBy;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public Boolean getIsActive() {
        return isActive;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
