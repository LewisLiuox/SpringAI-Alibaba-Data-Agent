package com.example.sales.controller;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 预设查询全链路 HTTP 集成测试：验证分页、增删改查、JSON 反序列化、400/404 映射以及批量事务回滚。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "sales.auth.enabled=false")
@ActiveProfiles("h2")
class PresetQueryControllerTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void resetDatabase() {
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator(
                new ClassPathResource("sql/h2/schema-h2.sql"),
                new ClassPathResource("sql/h2/data-h2.sql"));
        populator.execute(dataSource);
    }

    @Test
    void listsPresetQueriesWithPaginationAndActiveFilter() {
        ResponseEntity<JsonNode> response = restTemplate.getForEntity(
                "/api/preset-queries?activeOnly=true&page=2&size=1",
                JsonNode.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode body = response.getBody();
        assertNotNull(body);
        assertEquals(2, body.get("page").asInt());
        assertEquals(1, body.get("size").asInt());
        assertEquals(2, body.get("total").asLong());
        assertEquals(1, body.get("items").size());
        assertEquals("Cancelled Sales by Amount", body.get("items").get(0).get("title").asText());
    }

    @Test
    void createsUpdatesAndDeletesPresetQueryOverHttp() {
        Map<String, Object> createPayload = Map.of(
                "title", "High Amount Completed",
                "defaultStatus", "COMPLETED",
                "defaultSortBy", "AMOUNT");

        ResponseEntity<JsonNode> created = restTemplate.postForEntity(
                "/api/preset-queries",
                createPayload,
                JsonNode.class);

        assertEquals(HttpStatus.OK, created.getStatusCode());
        JsonNode createdBody = created.getBody();
        assertNotNull(createdBody);
        long newId = createdBody.get("id").asLong();
        assertTrue(newId > 0);
        assertEquals(0, createdBody.get("sortOrder").asInt());
        assertTrue(createdBody.get("isActive").asBoolean());

        // 局部修改：只传 title，原有 defaultStatus 和 defaultSortBy 保持不变
        ResponseEntity<JsonNode> updated = restTemplate.exchange(
                "/api/preset-queries/" + newId,
                HttpMethod.PUT,
                new HttpEntity<>(Map.of("title", "Updated Preset Title")),
                JsonNode.class);

        assertEquals(HttpStatus.OK, updated.getStatusCode());
        assertEquals("Updated Preset Title", updated.getBody().get("title").asText());
        assertEquals("COMPLETED", updated.getBody().get("defaultStatus").asText());

        // 删除后返回 200，再按 ID 查询返回 404
        ResponseEntity<JsonNode> deleted = restTemplate.exchange(
                "/api/preset-queries/" + newId,
                HttpMethod.DELETE,
                HttpEntity.EMPTY,
                JsonNode.class);
        assertEquals(HttpStatus.OK, deleted.getStatusCode());

        ResponseEntity<JsonNode> afterDelete = restTemplate.getForEntity(
                "/api/preset-queries/" + newId,
                JsonNode.class);
        assertEquals(HttpStatus.NOT_FOUND, afterDelete.getStatusCode());
    }

    @Test
    void returns400OnInvalidInputAnd404OnMissingId() {
        ResponseEntity<JsonNode> badCreate = restTemplate.postForEntity(
                "/api/preset-queries",
                Map.of("title", "Bad Sort", "defaultStatus", "COMPLETED", "defaultSortBy", "PRICE"),
                JsonNode.class);
        assertEquals(HttpStatus.BAD_REQUEST, badCreate.getStatusCode());
        assertEquals("defaultSortBy must be COUNT or AMOUNT.", badCreate.getBody().get("message").asText());

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<JsonNode> badJson = restTemplate.postForEntity(
                "/api/preset-queries",
                new HttpEntity<>("{broken-json", headers),
                JsonNode.class);
        assertEquals(HttpStatus.BAD_REQUEST, badJson.getStatusCode());

        ResponseEntity<JsonNode> missingDelete = restTemplate.exchange(
                "/api/preset-queries/999999",
                HttpMethod.DELETE,
                HttpEntity.EMPTY,
                JsonNode.class);
        assertEquals(HttpStatus.NOT_FOUND, missingDelete.getStatusCode());
    }

    @Test
    void replaceAllOverHttpRollsBackWhenSecondItemIsInvalid() {
        List<Map<String, Object>> payloadWithBadSecond = List.of(
                Map.of("title", "Temp 1", "defaultStatus", "COMPLETED", "defaultSortBy", "COUNT"),
                Map.of("title", "Temp 2", "defaultStatus", "COMPLETED", "defaultSortBy", "PRICE"));

        ResponseEntity<JsonNode> failed = restTemplate.exchange(
                "/api/preset-queries",
                HttpMethod.PUT,
                new HttpEntity<>(payloadWithBadSecond),
                JsonNode.class);
        assertEquals(HttpStatus.BAD_REQUEST, failed.getStatusCode());

        // 事务回滚后，HTTP 列表接口仍能查到原来的 2 条种子记录
        ResponseEntity<JsonNode> listAfterFailure = restTemplate.getForEntity(
                "/api/preset-queries",
                JsonNode.class);
        assertEquals(HttpStatus.OK, listAfterFailure.getStatusCode());
        assertEquals(2, listAfterFailure.getBody().get("total").asLong());
    }
}
