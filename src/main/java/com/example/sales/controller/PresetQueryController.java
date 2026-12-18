package com.example.sales.controller;

import com.example.sales.dto.PresetQueryPageResponse;
import com.example.sales.dto.PresetQueryRequest;
import com.example.sales.dto.PresetQueryResponse;
import com.example.sales.entity.PresetQuery;
import com.example.sales.service.PresetQueryService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 预设查询配置 HTTP 接口控制器：处理分页查询、详情、增删改与批量替换请求。
 */
@RestController
@RequestMapping("/api/preset-queries")
public class PresetQueryController {

    private final PresetQueryService presetQueryService;

    public PresetQueryController(PresetQueryService presetQueryService) {
        this.presetQueryService = presetQueryService;
    }

    @GetMapping
    public PresetQueryPageResponse listPresetQueries(
            @RequestParam(defaultValue = "false") boolean activeOnly,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        List<PresetQuery> entities = presetQueryService.list(activeOnly, page, size);
        long total = presetQueryService.count(activeOnly);
        return new PresetQueryPageResponse(toResponses(entities), page, size, total);
    }

    @GetMapping("/{id}")
    public PresetQueryResponse getPresetQuery(@PathVariable Long id) {
        return PresetQueryResponse.from(presetQueryService.getById(id));
    }

    @PostMapping
    public PresetQueryResponse createPresetQuery(@RequestBody PresetQueryRequest request) {
        PresetQuery entity = request == null ? null : request.toEntity();
        PresetQuery created = presetQueryService.create(entity);
        return PresetQueryResponse.from(created);
    }

    @PutMapping("/{id}")
    public PresetQueryResponse updatePresetQuery(
            @PathVariable Long id,
            @RequestBody PresetQueryRequest request) {
        PresetQuery entity = request == null ? null : request.toEntity();
        PresetQuery updated = presetQueryService.update(id, entity);
        return PresetQueryResponse.from(updated);
    }

    @PutMapping
    public List<PresetQueryResponse> replaceAllPresetQueries(@RequestBody List<PresetQueryRequest> requests) {
        List<PresetQuery> entities = new ArrayList<>();
        for (PresetQueryRequest request : requests) {
            entities.add(request == null ? null : request.toEntity());
        }
        return toResponses(presetQueryService.replaceAll(entities));
    }

    @DeleteMapping("/{id}")
    public Map<String, String> deletePresetQuery(@PathVariable Long id) {
        presetQueryService.delete(id);
        return Map.of("message", "Preset query deleted.");
    }

    private static List<PresetQueryResponse> toResponses(List<PresetQuery> entities) {
        List<PresetQueryResponse> responses = new ArrayList<>();
        for (PresetQuery entity : entities) {
            responses.add(PresetQueryResponse.from(entity));
        }
        return responses;
    }
}
