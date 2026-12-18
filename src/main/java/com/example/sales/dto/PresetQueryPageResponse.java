package com.example.sales.dto;

import java.util.List;

/**
 * 分页列表返回 DTO：除了当前页数据 items，还携带 page、size 与 total 总条数。
 */
public class PresetQueryPageResponse {

    private final List<PresetQueryResponse> items;
    private final int page;
    private final int size;
    private final long total;

    public PresetQueryPageResponse(List<PresetQueryResponse> items, int page, int size, long total) {
        this.items = items;
        this.page = page;
        this.size = size;
        this.total = total;
    }

    public List<PresetQueryResponse> getItems() {
        return items;
    }

    public int getPage() {
        return page;
    }

    public int getSize() {
        return size;
    }

    public long getTotal() {
        return total;
    }
}
