package com.example.sales.controller;

import com.example.sales.dto.PresetQueryRequest;
import com.example.sales.dto.SalesAskRequest;
import com.example.sales.security.ApiKeyAuthInterceptor;
import com.example.sales.security.AuthContextHolder;
import com.example.sales.security.AuthPrincipal;
import com.example.sales.security.AuthRole;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 权限第 1 节全链路 HTTP 鉴权集成测试（开启 sales.auth.enabled=true）：
 * 验证 401 拦截、ANALYST 只读查询放行（含 POST /nl2sql）、ANALYST 写入预设 403、ADMIN 写入放行，
 * 以及拦截器 afterCompletion 在异常情况下也清理 ThreadLocal 防止串号。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "sales.auth.enabled=true")
@ActiveProfiles("h2")
class ApiAuthControllerTest {

    private static final String CATALOG_KEY = "catalog-key-dev";
    private static final String ANALYST_KEY = "analyst-key-dev";
    private static final String ADMIN_KEY = "admin-key-dev";

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ApiKeyAuthInterceptor authInterceptor;

    @MockitoBean
    private ChatModel chatModel;

    @MockitoBean
    private EmbeddingModel embeddingModel;

    @AfterEach
    void cleanupThreadLocal() {
        AuthContextHolder.clear();
    }

    @Test
    void rejectsMissingOrInvalidApiKeyWith401() {
        ResponseEntity<JsonNode> missingKeyResponse = restTemplate.getForEntity(
                "/api/sales?startDate=2026-12-01&endDate=2026-12-10",
                JsonNode.class);
        assertEquals(HttpStatus.UNAUTHORIZED, missingKeyResponse.getStatusCode());
        assertNotNull(missingKeyResponse.getBody());
        assertEquals("Missing or invalid API key.", missingKeyResponse.getBody().get("message").asText());

        HttpHeaders badHeaders = new HttpHeaders();
        badHeaders.set(ApiKeyAuthInterceptor.API_KEY_HEADER, "wrong-key");
        ResponseEntity<JsonNode> wrongKeyResponse = restTemplate.exchange(
                "/api/preset-queries",
                HttpMethod.POST,
                new HttpEntity<>(presetRequest("Hack", "COMPLETED", "COUNT", 9, true), badHeaders),
                JsonNode.class);
        assertEquals(HttpStatus.UNAUTHORIZED, wrongKeyResponse.getStatusCode());
    }

    @Test
    void allowsAnalystToCallReadApisAndPostNl2SqlQuery() {
        HttpHeaders analystHeaders = keyHeaders(ANALYST_KEY);

        ResponseEntity<JsonNode> salesResponse = restTemplate.exchange(
                "/api/sales?startDate=2026-12-01&endDate=2026-12-10",
                HttpMethod.GET,
                new HttpEntity<>(analystHeaders),
                JsonNode.class);
        assertEquals(HttpStatus.OK, salesResponse.getStatusCode());

        ResponseEntity<JsonNode> listPresetResponse = restTemplate.exchange(
                "/api/preset-queries",
                HttpMethod.GET,
                new HttpEntity<>(analystHeaders),
                JsonNode.class);
        assertEquals(HttpStatus.OK, listPresetResponse.getStatusCode());

        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(
                new AssistantMessage("""
                        {"action":"EXECUTE","sql":"SELECT goods_name FROM products ORDER BY id ASC LIMIT 1","message":null}
                        """)))));
        ResponseEntity<JsonNode> nl2sqlResponse = restTemplate.exchange(
                "/api/sales/nl2sql",
                HttpMethod.POST,
                new HttpEntity<>(new SalesAskRequest("查第一个商品"), analystHeaders),
                JsonNode.class);
        assertEquals(HttpStatus.OK, nl2sqlResponse.getStatusCode());
        assertNotNull(nl2sqlResponse.getBody());
        assertEquals("EXECUTE", nl2sqlResponse.getBody().get("action").asText());
    }

    @Test
    void rejectsAnalystOnPresetWriteEndpointsWith403() {
        HttpHeaders analystHeaders = keyHeaders(ANALYST_KEY);
        PresetQueryRequest payload = presetRequest("New Preset", "COMPLETED", "COUNT", 3, true);

        ResponseEntity<JsonNode> createRes = restTemplate.exchange(
                "/api/preset-queries",
                HttpMethod.POST,
                new HttpEntity<>(payload, analystHeaders),
                JsonNode.class);
        assertEquals(HttpStatus.FORBIDDEN, createRes.getStatusCode());
        assertNotNull(createRes.getBody());
        assertEquals("Admin role is required for this operation.", createRes.getBody().get("message").asText());

        ResponseEntity<JsonNode> updateRes = restTemplate.exchange(
                "/api/preset-queries/1",
                HttpMethod.PUT,
                new HttpEntity<>(payload, analystHeaders),
                JsonNode.class);
        assertEquals(HttpStatus.FORBIDDEN, updateRes.getStatusCode());

        ResponseEntity<JsonNode> replaceRes = restTemplate.exchange(
                "/api/preset-queries",
                HttpMethod.PUT,
                new HttpEntity<>(List.of(payload), analystHeaders),
                JsonNode.class);
        assertEquals(HttpStatus.FORBIDDEN, replaceRes.getStatusCode());

        ResponseEntity<JsonNode> deleteRes = restTemplate.exchange(
                "/api/preset-queries/1",
                HttpMethod.DELETE,
                new HttpEntity<>(analystHeaders),
                JsonNode.class);
        assertEquals(HttpStatus.FORBIDDEN, deleteRes.getStatusCode());
    }

    @Test
    void allowsAdminToCreateAndDeletePresetQueries() {
        HttpHeaders adminHeaders = keyHeaders(ADMIN_KEY);
        PresetQueryRequest payload = presetRequest("Admin Preset", "COMPLETED", "AMOUNT", 5, true);

        ResponseEntity<JsonNode> createRes = restTemplate.exchange(
                "/api/preset-queries",
                HttpMethod.POST,
                new HttpEntity<>(payload, adminHeaders),
                JsonNode.class);
        assertEquals(HttpStatus.OK, createRes.getStatusCode());
        assertNotNull(createRes.getBody());
        long createdId = createRes.getBody().get("id").asLong();

        ResponseEntity<JsonNode> deleteRes = restTemplate.exchange(
                "/api/preset-queries/" + createdId,
                HttpMethod.DELETE,
                new HttpEntity<>(adminHeaders),
                JsonNode.class);
        assertEquals(HttpStatus.OK, deleteRes.getStatusCode());
    }

    @Test
    void setsAuthPrincipalOnPreHandleAndClearsInAfterCompletionEvenOnException() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sales");
        request.addHeader(ApiKeyAuthInterceptor.API_KEY_HEADER, ANALYST_KEY);
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = authInterceptor.preHandle(request, response, new Object());
        assertTrue(allowed);
        AuthPrincipal principal = AuthContextHolder.get();
        assertNotNull(principal);
        assertEquals("analyst", principal.clientId());
        assertEquals(AuthRole.ANALYST, principal.role());

        // 模拟 Controller 中途抛异常时，Spring MVC 依然触发 afterCompletion 清理 ThreadLocal
        authInterceptor.afterCompletion(request, response, new Object(), new IllegalArgumentException("bad date"));
        assertNull(AuthContextHolder.get());
    }

    @Test
    void rejectsCatalogOnPresetWriteEndpointsWith403() {
        HttpHeaders catalogHeaders = keyHeaders(CATALOG_KEY);
        ResponseEntity<JsonNode> createRes = restTemplate.exchange(
                "/api/preset-queries",
                HttpMethod.POST,
                new HttpEntity<>(presetRequest("Catalog Hack", "COMPLETED", "COUNT", 4, true), catalogHeaders),
                JsonNode.class);
        assertEquals(HttpStatus.FORBIDDEN, createRes.getStatusCode());
    }

    @Test
    void restrictsCatalogSchemaAndBlocksUnauthorizedOrdersInSyncNl2Sql() {
        HttpHeaders catalogHeaders = keyHeaders(CATALOG_KEY);
        AtomicReference<String> seenPrompt = new AtomicReference<>();

        // 1. 允许的表（products）：Prompt 中只能看见 products，且可执行成功
        when(chatModel.call(any(Prompt.class))).thenAnswer(invocation -> {
            Prompt prompt = invocation.getArgument(0);
            seenPrompt.set(prompt.getContents());
            return new ChatResponse(List.of(new Generation(new AssistantMessage("""
                    {"action":"EXECUTE","sql":"SELECT goods_name FROM products ORDER BY id ASC LIMIT 1","message":null}
                    """))));
        });
        ResponseEntity<JsonNode> allowedRes = restTemplate.exchange(
                "/api/sales/nl2sql",
                HttpMethod.POST,
                new HttpEntity<>(new SalesAskRequest("有哪些商品"), catalogHeaders),
                JsonNode.class);
        assertEquals(HttpStatus.OK, allowedRes.getStatusCode());
        assertNotNull(seenPrompt.get());
        assertTrue(seenPrompt.get().contains("Table: products"));
        assertFalse(seenPrompt.get().contains("Table: orders"));
        assertFalse(seenPrompt.get().contains("Table: order_items"));

        // 2. 越权表（orders）：即使模型试图查 orders，SqlSafetyValidator 也必须按当前身份白名单拦截
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("""
                {"action":"EXECUTE","sql":"SELECT COUNT(*) AS cnt FROM orders","message":null}
                """)))));
        ResponseEntity<JsonNode> blockedRes = restTemplate.exchange(
                "/api/sales/nl2sql",
                HttpMethod.POST,
                new HttpEntity<>(new SalesAskRequest("上个月卖了多少单"), catalogHeaders),
                JsonNode.class);
        assertEquals(HttpStatus.BAD_GATEWAY, blockedRes.getStatusCode());
        assertNotNull(blockedRes.getBody());
        assertEquals("LLM service returned an invalid response.", blockedRes.getBody().get("message").asText());
    }

    @Test
    void propagatesAuthPrincipalToStreamWorkersAndEnforcesTableIsolation() throws Exception {
        // 1. CATALOG 用户走 SSE 流式查 products：工作线程必须拿到 ["products"] 并成功返回结果
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("""
                {"action":"EXECUTE","sql":"SELECT goods_name FROM products ORDER BY id ASC LIMIT 1","message":null}
                """)))));
        String catalogOkBody = executeSseQuery("查第一个商品", CATALOG_KEY);
        assertTrue(catalogOkBody.contains("event:result"));
        assertTrue(catalogOkBody.contains("\"Apple\""));
        assertTrue(catalogOkBody.contains("event:complete"));

        // 2. CATALOG 用户走 SSE 流式试图查 orders：工作线程必须严格拦截，不能因为跨线程丢身份或退回默认白名单而放行
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("""
                {"action":"EXECUTE","sql":"SELECT COUNT(*) AS cnt FROM orders","message":null}
                """)))));
        String catalogBlockedBody = executeSseQuery("查总订单数", CATALOG_KEY);
        assertTrue(catalogBlockedBody.contains("Query references unauthorized tables: orders"));
        assertTrue(catalogBlockedBody.contains("event:error"));
        assertTrue(catalogBlockedBody.contains("event:complete"));

        // 3. ANALYST 用户走 SSE 流式查 orders：拥有 orders 白名单，正常通过并出结果
        String analystOkBody = executeSseQuery("查总订单数", ANALYST_KEY);
        assertTrue(analystOkBody.contains("event:result"));
        assertTrue(analystOkBody.contains("event:complete"));
    }

    private String executeSseQuery(String question, String apiKey) throws Exception {
        String encodedQuestion = URLEncoder.encode(question, StandardCharsets.UTF_8);
        String url = "http://localhost:" + port + "/api/sales/nl2sql/stream?question=" + encodedQuestion;
        HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
        conn.setRequestMethod("GET");
        conn.setRequestProperty("Accept", MediaType.TEXT_EVENT_STREAM_VALUE);
        conn.setRequestProperty(ApiKeyAuthInterceptor.API_KEY_HEADER, apiKey);
        conn.setConnectTimeout(5_000);
        conn.setReadTimeout(10_000);

        assertEquals(200, conn.getResponseCode());
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
        } finally {
            conn.disconnect();
        }
        return String.join("\n", lines);
    }

    private static HttpHeaders keyHeaders(String apiKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(ApiKeyAuthInterceptor.API_KEY_HEADER, apiKey);
        return headers;
    }

    private static PresetQueryRequest presetRequest(
            String title,
            String status,
            String sortBy,
            int sortOrder,
            boolean active) {
        PresetQueryRequest request = new PresetQueryRequest();
        request.setTitle(title);
        request.setDefaultStatus(status);
        request.setDefaultSortBy(sortBy);
        request.setSortOrder(sortOrder);
        request.setIsActive(active);
        return request;
    }
}
