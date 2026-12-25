package com.example.sales.controller;

import com.example.sales.dto.IntentAction;
import com.example.sales.dto.SalesAskRequest;
import com.example.sales.dto.SalesQueryIntent;
import com.example.sales.exception.LlmGatewayException;
import com.example.sales.service.SalesIntentExtractor;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.ResourceAccessException;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * POST /api/sales/ask 离线集成测试：用 @MockitoBean 替身模拟大模型各种返回与故障，
 * 真实走通 Controller -> SalesService -> JdbcSalesRepository -> H2 -> GlobalExceptionHandler 全链路。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "sales.auth.enabled=false")
@ActiveProfiles("h2")
class SalesAskControllerTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @MockitoBean
    private SalesIntentExtractor salesIntentExtractor;

    @Test
    void returnsQueryIntentAndDatabaseSalesWhenActionIsQuery() {
        SalesQueryIntent intent = new SalesQueryIntent(
                IntentAction.QUERY,
                "COMPLETED",
                LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 10),
                "COUNT",
                null);
        when(salesIntentExtractor.extract(eq("Query Dec 1 to Dec 10 completed sales"), any()))
                .thenReturn(intent);

        ResponseEntity<JsonNode> response = restTemplate.postForEntity(
                "/api/sales/ask",
                new SalesAskRequest("Query Dec 1 to Dec 10 completed sales"),
                JsonNode.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode body = response.getBody();
        assertNotNull(body);
        assertEquals("QUERY", body.get("action").asText());
        assertEquals("2026-12-01", body.get("intent").get("startDate").asText());
        assertEquals("2026-12-10", body.get("intent").get("endDate").asText());
        assertTrue(body.get("message").isNull());

        JsonNode sales = body.get("sales");
        assertTrue(sales.isArray());
        assertEquals(2, sales.size());
        assertEquals("Apple", sales.get(0).get("goodsName").asText());
        assertEquals(5, sales.get(0).get("totalCount").asInt());
        assertEquals(0, new BigDecimal("27.50").compareTo(sales.get(0).get("totalAmount").decimalValue()));
        assertEquals("Banana", sales.get(1).get("goodsName").asText());
        assertEquals(4, sales.get(1).get("totalCount").asInt());
    }

    @Test
    void returns200WithMessageAndEmptySalesWhenActionIsClarify() {
        SalesQueryIntent intent = new SalesQueryIntent(
                IntentAction.CLARIFY,
                null,
                null,
                null,
                null,
                "Please provide the date range you want to query.");
        when(salesIntentExtractor.extract(eq("Check sales"), any())).thenReturn(intent);

        ResponseEntity<JsonNode> response = restTemplate.postForEntity(
                "/api/sales/ask",
                new SalesAskRequest("Check sales"),
                JsonNode.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode body = response.getBody();
        assertNotNull(body);
        assertEquals("CLARIFY", body.get("action").asText());
        assertEquals("Please provide the date range you want to query.", body.get("message").asText());
        assertTrue(body.get("sales").isArray());
        assertEquals(0, body.get("sales").size());
    }

    @Test
    void returns200WithMessageAndEmptySalesWhenActionIsUnsupported() {
        SalesQueryIntent intent = new SalesQueryIntent(
                IntentAction.UNSUPPORTED,
                null,
                null,
                null,
                null,
                "Only product sales queries are supported.");
        when(salesIntentExtractor.extract(eq("What is the weather today?"), any())).thenReturn(intent);

        ResponseEntity<JsonNode> response = restTemplate.postForEntity(
                "/api/sales/ask",
                new SalesAskRequest("What is the weather today?"),
                JsonNode.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode body = response.getBody();
        assertNotNull(body);
        assertEquals("UNSUPPORTED", body.get("action").asText());
        assertEquals("Only product sales queries are supported.", body.get("message").asText());
        assertEquals(0, body.get("sales").size());
    }

    @Test
    void returns400WithoutCallingLlmWhenQuestionIsBlank() {
        ResponseEntity<JsonNode> response = restTemplate.postForEntity(
                "/api/sales/ask",
                new SalesAskRequest("   "),
                JsonNode.class);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("question must not be blank.", response.getBody().get("message").asText());
        verifyNoInteractions(salesIntentExtractor);
    }

    @Test
    void returns400WhenExtractedDateRangeExceeds90Days() {
        SalesQueryIntent overLimitIntent = new SalesQueryIntent(
                IntentAction.QUERY,
                "COMPLETED",
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 4, 2),
                "COUNT",
                null);
        when(salesIntentExtractor.extract(eq("Check sales over 90 days"), any())).thenReturn(overLimitIntent);

        ResponseEntity<JsonNode> response = restTemplate.postForEntity(
                "/api/sales/ask",
                new SalesAskRequest("Check sales over 90 days"),
                JsonNode.class);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("date range must not exceed 90 days.", response.getBody().get("message").asText());
    }

    @Test
    void returns504WhenLlmCallTimesOut() {
        when(salesIntentExtractor.extract(eq("Timeout test"), any()))
                .thenThrow(new ResourceAccessException("Read timed out"));

        ResponseEntity<JsonNode> response = restTemplate.postForEntity(
                "/api/sales/ask",
                new SalesAskRequest("Timeout test"),
                JsonNode.class);

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("LLM service timed out or is unreachable.", response.getBody().get("message").asText());
    }

    @Test
    void returns502WhenLlmReturnsInvalidOutputOrUpstreamError() {
        when(salesIntentExtractor.extract(eq("Broken json test"), any()))
                .thenThrow(new LlmGatewayException("Failed to parse structured intent."));

        ResponseEntity<JsonNode> parseFailure = restTemplate.postForEntity(
                "/api/sales/ask",
                new SalesAskRequest("Broken json test"),
                JsonNode.class);

        assertEquals(HttpStatus.BAD_GATEWAY, parseFailure.getStatusCode());
        assertNotNull(parseFailure.getBody());
        assertEquals("LLM service returned an invalid response.", parseFailure.getBody().get("message").asText());

        when(salesIntentExtractor.extract(eq("Unauthorized api key test"), any()))
                .thenThrow(new NonTransientAiException("HTTP 401 Unauthorized"));

        ResponseEntity<JsonNode> upstreamFailure = restTemplate.postForEntity(
                "/api/sales/ask",
                new SalesAskRequest("Unauthorized api key test"),
                JsonNode.class);

        assertEquals(HttpStatus.BAD_GATEWAY, upstreamFailure.getStatusCode());
        assertNotNull(upstreamFailure.getBody());
        assertEquals("LLM service returned an invalid response.", upstreamFailure.getBody().get("message").asText());
    }
}
