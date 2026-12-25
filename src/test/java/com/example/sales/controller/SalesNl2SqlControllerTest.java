package com.example.sales.controller;

import com.example.sales.dto.SalesAskRequest;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.ResourceAccessException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * POST /api/sales/nl2sql 离线全链路集成测试：
 * 仅用 @MockitoBean 替身模拟最底层的 ChatModel（不连外部大模型），
 * 真实走通 SalesController -> TextToSqlService -> SchemaMetadataService -> SqlSafetyValidator -> ReadOnlySqlExecutor -> H2 -> GlobalExceptionHandler。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "sales.auth.enabled=false")
@ActiveProfiles("h2")
class SalesNl2SqlControllerTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @MockitoBean
    private ChatModel chatModel;

    @Test
    void executesValidGeneratedSelectAndReturnsDatabaseRows() {
        String sql = """
                SELECT p.goods_name, SUM(oi.quantity) AS total_count
                FROM orders o
                JOIN order_items oi ON o.id = oi.order_id
                JOIN products p ON oi.product_id = p.id
                WHERE o.status = 'COMPLETED'
                  AND o.order_date >= '2026-12-01'
                  AND o.order_date < '2027-01-01'
                GROUP BY p.id, p.goods_name
                ORDER BY total_count DESC, p.goods_name ASC
                LIMIT 1
                """.strip();
        stubModelResponse("""
                {
                  "action": "EXECUTE",
                  "sql": "%s",
                  "message": null
                }
                """.formatted(escapeJson(sql)));

        ResponseEntity<JsonNode> response = restTemplate.postForEntity(
                "/api/sales/nl2sql",
                new SalesAskRequest("2026年12月销量最高的商品是什么"),
                JsonNode.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode body = response.getBody();
        assertNotNull(body);
        assertEquals("EXECUTE", body.get("action").asText());
        assertEquals(sql, body.get("sql").asText());
        assertTrue(body.get("message").isNull());

        JsonNode result = body.get("result");
        assertNotNull(result);
        assertEquals("goods_name", result.get("columns").get(0).asText());
        assertEquals("total_count", result.get("columns").get(1).asText());
        assertEquals(1, result.get("rows").size());
        assertEquals("Apple", result.get("rows").get(0).get("goods_name").asText());
        assertEquals(5, result.get("rows").get(0).get("total_count").asInt());
    }

    @Test
    void returns200WithEmptyRowsWhenQueryMatchesNoData() {
        String sql = "SELECT p.goods_name FROM products p JOIN order_items oi ON p.id = oi.product_id JOIN orders o ON oi.order_id = o.id WHERE o.order_date >= '2099-01-01'";
        stubModelResponse("""
                {
                  "action": "EXECUTE",
                  "sql": "%s",
                  "message": null
                }
                """.formatted(escapeJson(sql)));

        ResponseEntity<JsonNode> response = restTemplate.postForEntity(
                "/api/sales/nl2sql",
                new SalesAskRequest("2099年的销量"),
                JsonNode.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode body = response.getBody();
        assertNotNull(body);
        assertEquals("EXECUTE", body.get("action").asText());
        assertEquals("goods_name", body.get("result").get("columns").get(0).asText());
        assertEquals(0, body.get("result").get("rows").size());
    }

    @Test
    void returns200WithMessageWhenModelRejectsOutOfScopeOrWriteRequest() {
        stubModelResponse("""
                {
                  "action": "REJECT",
                  "sql": null,
                  "message": "仅支持商品和订单销量相关的只读查询，不支持删改数据或查无关内容。"
                }
                """);

        ResponseEntity<JsonNode> response = restTemplate.postForEntity(
                "/api/sales/nl2sql",
                new SalesAskRequest("帮我把所有取消订单删掉"),
                JsonNode.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode body = response.getBody();
        assertNotNull(body);
        assertEquals("REJECT", body.get("action").asText());
        assertTrue(body.get("sql").isNull());
        assertTrue(body.get("result").isNull());
        assertEquals("仅支持商品和订单销量相关的只读查询，不支持删改数据或查无关内容。", body.get("message").asText());
    }

    @Test
    void returns400WithoutCallingModelWhenQuestionIsBlank() {
        ResponseEntity<JsonNode> response = restTemplate.postForEntity(
                "/api/sales/nl2sql",
                new SalesAskRequest("   "),
                JsonNode.class);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("question must not be blank.", response.getBody().get("message").asText());
        verifyNoInteractions(chatModel);
    }

    @Test
    void returns502WhenModelReturnsMalformedJsonOrEmptySql() {
        stubModelResponse("not-a-json-response");
        ResponseEntity<JsonNode> malformed = restTemplate.postForEntity(
                "/api/sales/nl2sql",
                new SalesAskRequest("查一下销量"),
                JsonNode.class);
        assertEquals(HttpStatus.BAD_GATEWAY, malformed.getStatusCode());
        assertNotNull(malformed.getBody());
        assertEquals("LLM service returned an invalid response.", malformed.getBody().get("message").asText());

        stubModelResponse("""
                {
                  "action": "EXECUTE",
                  "sql": "   ",
                  "message": null
                }
                """);
        ResponseEntity<JsonNode> emptySql = restTemplate.postForEntity(
                "/api/sales/nl2sql",
                new SalesAskRequest("查一下销量"),
                JsonNode.class);
        assertEquals(HttpStatus.BAD_GATEWAY, emptySql.getStatusCode());
        assertNotNull(emptySql.getBody());
        assertEquals("LLM service returned an invalid response.", emptySql.getBody().get("message").asText());
    }

    @Test
    void returns502WithoutLeakingTableDetailsWhenSqlFailsSafetyOrExecution() {
        // 1. 写操作被 Druid AST 拦下
        stubModelResponse("""
                {
                  "action": "EXECUTE",
                  "sql": "DELETE FROM orders",
                  "message": null
                }
                """);
        ResponseEntity<JsonNode> writeAttempt = restTemplate.postForEntity(
                "/api/sales/nl2sql",
                new SalesAskRequest("删掉订单"),
                JsonNode.class);
        assertEquals(HttpStatus.BAD_GATEWAY, writeAttempt.getStatusCode());
        assertEquals("LLM service returned an invalid response.", writeAttempt.getBody().get("message").asText());

        // 2. 越权访问白名单之外的表被拦下，且不泄露表名
        stubModelResponse("""
                {
                  "action": "EXECUTE",
                  "sql": "SELECT * FROM preset_query",
                  "message": null
                }
                """);
        ResponseEntity<JsonNode> unauthorized = restTemplate.postForEntity(
                "/api/sales/nl2sql",
                new SalesAskRequest("看看预设表"),
                JsonNode.class);
        assertEquals(HttpStatus.BAD_GATEWAY, unauthorized.getStatusCode());
        String unauthorizedMsg = unauthorized.getBody().get("message").asText();
        assertEquals("LLM service returned an invalid response.", unauthorizedMsg);
        assertFalse(unauthorizedMsg.contains("preset_query"));

        // 3. 语法合法但列名幻觉导致 H2 执行报错，同样映射为 502 而非 500
        stubModelResponse("""
                {
                  "action": "EXECUTE",
                  "sql": "SELECT non_existent_column FROM products",
                  "message": null
                }
                """);
        ResponseEntity<JsonNode> badColumn = restTemplate.postForEntity(
                "/api/sales/nl2sql",
                new SalesAskRequest("查不存在的列"),
                JsonNode.class);
        assertEquals(HttpStatus.BAD_GATEWAY, badColumn.getStatusCode());
        String badColumnMsg = badColumn.getBody().get("message").asText();
        assertEquals("LLM service returned an invalid response.", badColumnMsg);
        assertFalse(badColumnMsg.contains("non_existent_column"));
    }

    @Test
    void returns504WhenModelCallTimesOut() {
        when(chatModel.call(any(Prompt.class)))
                .thenThrow(new ResourceAccessException("Read timed out"));

        ResponseEntity<JsonNode> response = restTemplate.postForEntity(
                "/api/sales/nl2sql",
                new SalesAskRequest("超时测试"),
                JsonNode.class);

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("LLM service timed out or is unreachable.", response.getBody().get("message").asText());
    }

    private void stubModelResponse(String content) {
        ChatResponse response = new ChatResponse(List.of(new Generation(new AssistantMessage(content))));
        when(chatModel.call(any(Prompt.class))).thenReturn(response);
    }

    private static String escapeJson(String text) {
        return text.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n");
    }
}
