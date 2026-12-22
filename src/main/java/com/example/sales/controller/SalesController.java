package com.example.sales.controller;

import com.example.sales.dto.IntentAction;
import com.example.sales.dto.ProductSalesResponse;
import com.example.sales.dto.SalesAskRequest;
import com.example.sales.dto.SalesAskResponse;
import com.example.sales.dto.SalesNl2SqlResponse;
import com.example.sales.dto.SalesQueryIntent;
import com.example.sales.entity.ProductSales;
import com.example.sales.service.SalesIntentExtractor;
import com.example.sales.service.SalesService;
import com.example.sales.service.SqlStreamService;
import com.example.sales.service.TextToSqlService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 销量统计 HTTP 接口控制器：负责接收请求参数、调用服务层并返回 JSON DTO。
 */
@RestController
@RequestMapping("/api/sales")
public class SalesController {

    private final SalesService salesService;
    private final SalesIntentExtractor salesIntentExtractor;
    private final TextToSqlService textToSqlService;
    private final SqlStreamService sqlStreamService;

    public SalesController(
            SalesService salesService,
            SalesIntentExtractor salesIntentExtractor,
            TextToSqlService textToSqlService,
            SqlStreamService sqlStreamService) {
        this.salesService = salesService;
        this.salesIntentExtractor = salesIntentExtractor;
        this.textToSqlService = textToSqlService;
        this.sqlStreamService = sqlStreamService;
    }

    @GetMapping
    public List<ProductSalesResponse> getSales(
            @RequestParam LocalDate startDate,
            @RequestParam LocalDate endDate,
            @RequestParam(defaultValue = "COMPLETED") String status,
            @RequestParam(defaultValue = "COUNT") String sortBy) {
        List<ProductSales> summaries = salesService.getSales(status, startDate, endDate, sortBy);
        return toResponses(summaries);
    }

    //自然语言转固定的参数查询
    @PostMapping("/ask")
    public SalesAskResponse ask(@RequestBody SalesAskRequest request) {
        if (request == null || request.question() == null || request.question().isBlank()) {
            throw new IllegalArgumentException("question must not be blank.");
        }
        SalesQueryIntent intent = salesIntentExtractor.extract(request.question(), null);

        if (intent.action() == IntentAction.QUERY) {
            List<ProductSales> summaries = salesService.getSales(
                    intent.status(),
                    intent.startDate(),
                    intent.endDate(),
                    intent.sortBy());
            List<ProductSalesResponse> responses = toResponses(summaries);
            return SalesAskResponse.ofQuery(intent, responses);
        } else {
            return SalesAskResponse.ofMessage(intent);
        }
    }

    @PostMapping("/nl2sql")
    public SalesNl2SqlResponse nl2sql(@RequestBody SalesAskRequest request) {
        String question = request == null ? null : request.question();
        return textToSqlService.query(question);
    }

    @GetMapping("/nl2sql/stream")
    public SseEmitter streamNl2Sql(
            @RequestParam String question,
            @RequestParam(required = false) String runId) {
        return sqlStreamService.startStream(question, runId);
    }

    @PostMapping("/nl2sql/stop")
    public ResponseEntity<Void> stopNl2Sql(@RequestParam String runId) {
        sqlStreamService.stopStream(runId);
        return ResponseEntity.noContent().build();
    }

    private static List<ProductSalesResponse> toResponses(List<ProductSales> summaries) {
        List<ProductSalesResponse> responses = new ArrayList<>();
        for (ProductSales summary : summaries) {
            responses.add(ProductSalesResponse.from(summary));
        }
        return responses;
    }
}
