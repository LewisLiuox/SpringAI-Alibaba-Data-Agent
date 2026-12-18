package com.example.sales.dto;

import com.example.sales.entity.PresetQuery;

/**
 * 接收前端新增或修改预设查询的 JSON 请求体 DTO（相当于输入 Schema）。
 */
public class PresetQueryRequest {

    private String title;
    private String defaultStatus;
    private String defaultSortBy;
    private Integer sortOrder;
    private Boolean isActive;

    // Jackson 反序列化请求体 JSON 时，会先调用无参构造器，再调 setter 填入各字段
    public PresetQueryRequest() {
    }

    public PresetQuery toEntity() {
        PresetQuery entity = new PresetQuery();
        entity.setTitle(title);
        entity.setDefaultStatus(defaultStatus);
        entity.setDefaultSortBy(defaultSortBy);
        entity.setSortOrder(sortOrder);
        entity.setIsActive(isActive);
        return entity;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDefaultStatus() {
        return defaultStatus;
    }

    public void setDefaultStatus(String defaultStatus) {
        this.defaultStatus = defaultStatus;
    }

    public String getDefaultSortBy() {
        return defaultSortBy;
    }

    public void setDefaultSortBy(String defaultSortBy) {
        this.defaultSortBy = defaultSortBy;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
    }

    public Boolean getIsActive() {
        return isActive;
    }

    public void setIsActive(Boolean isActive) {
        this.isActive = isActive;
    }
}
