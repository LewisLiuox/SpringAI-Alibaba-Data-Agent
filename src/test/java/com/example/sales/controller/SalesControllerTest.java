package com.example.sales.controller;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 启动完整 Spring Boot + 内嵌 Tomcat + h2 Profile（自动执行 schema-h2.sql 与 data-h2.sql），
 * 发真实 HTTP 请求验证 GET /api/sales 的 200 / 400 / 500 契约。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "sales.auth.enabled=false")
@ActiveProfiles("h2")
class SalesControllerTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private DataSource dataSource;

    @Test
    void returnsCompletedSalesSortedByCountByDefault() {
        ResponseEntity<JsonNode> response = restTemplate.getForEntity(
                "/api/sales?startDate=2026-12-01&endDate=2026-12-10",
                JsonNode.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode body = response.getBody();
        assertNotNull(body);
        assertTrue(body.isArray());
        assertEquals(2, body.size());
        assertEquals("Apple", body.get(0).get("goodsName").asText());
        assertEquals(5, body.get(0).get("totalCount").asInt());
        assertEquals(0, new BigDecimal("27.50").compareTo(body.get(0).get("totalAmount").decimalValue()));
        assertEquals("Banana", body.get(1).get("goodsName").asText());
        assertEquals(4, body.get(1).get("totalCount").asInt());
    }

    @Test
    void supportsFilteringCancelledOrdersAndSortingByAmount() {
        ResponseEntity<JsonNode> response = restTemplate.getForEntity(
                "/api/sales?startDate=2026-12-01&endDate=2026-12-10&status=CANCELLED&sortBy=AMOUNT",
                JsonNode.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode body = response.getBody();
        assertNotNull(body);
        assertEquals(1, body.size());
        assertEquals("Banana", body.get(0).get("goodsName").asText());
        assertEquals(5, body.get(0).get("totalCount").asInt());
        assertEquals(0, new BigDecimal("16.00").compareTo(body.get(0).get("totalAmount").decimalValue()));
    }

    @Test
    void returnsEmptyArrayWhenNoMatchingOrdersExist() {
        ResponseEntity<JsonNode> response = restTemplate.getForEntity(
                "/api/sales?startDate=2026-12-20&endDate=2026-12-25",
                JsonNode.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode body = response.getBody();
        assertNotNull(body);
        assertTrue(body.isArray());
        assertEquals(0, body.size());
    }

    @Test
    void returns400WhenRequiredParameterIsMissing() {
        ResponseEntity<JsonNode> response = restTemplate.getForEntity(
                "/api/sales?startDate=2026-12-01",
                JsonNode.class);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        JsonNode body = response.getBody();
        assertNotNull(body);
        assertTrue(body.get("message").asText().contains("endDate"));
    }

    @Test
    void returns400WhenDateFormatIsInvalid() {
        ResponseEntity<JsonNode> response = restTemplate.getForEntity(
                "/api/sales?startDate=2026-13-45&endDate=2026-12-10",
                JsonNode.class);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        JsonNode body = response.getBody();
        assertNotNull(body);
        assertTrue(body.get("message").asText().contains("startDate"));
    }

    @Test
    void returns400WhenBusinessRuleIsViolated() {
        ResponseEntity<JsonNode> badDateRange = restTemplate.getForEntity(
                "/api/sales?startDate=2026-12-10&endDate=2026-12-01",
                JsonNode.class);
        assertEquals(HttpStatus.BAD_REQUEST, badDateRange.getStatusCode());
        assertEquals("endDate must not be before startDate.", badDateRange.getBody().get("message").asText());

        ResponseEntity<JsonNode> badSortBy = restTemplate.getForEntity(
                "/api/sales?startDate=2026-12-01&endDate=2026-12-10&sortBy=PRICE",
                JsonNode.class);
        assertEquals(HttpStatus.BAD_REQUEST, badSortBy.getStatusCode());
        assertEquals("sortBy must be COUNT or AMOUNT.", badSortBy.getBody().get("message").asText());
    }

    @Test
    void enforcesMax90DayDateRangeOverHttp() {
        ResponseEntity<JsonNode> exactly90Days = restTemplate.getForEntity(
                "/api/sales?startDate=2026-01-01&endDate=2026-04-01",
                JsonNode.class);
        assertEquals(HttpStatus.OK, exactly90Days.getStatusCode());
        assertNotNull(exactly90Days.getBody());
        assertTrue(exactly90Days.getBody().isArray());

        ResponseEntity<JsonNode> days91 = restTemplate.getForEntity(
                "/api/sales?startDate=2026-01-01&endDate=2026-04-02",
                JsonNode.class);
        assertEquals(HttpStatus.BAD_REQUEST, days91.getStatusCode());
        assertNotNull(days91.getBody());
        assertEquals("date range must not exceed 90 days.", days91.getBody().get("message").asText());
    }

    @Test
    void returns500WithoutLeakingSqlDetailsWhenDatabaseFails() throws SQLException {
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute("DROP TABLE order_items");
            stmt.execute("DROP TABLE orders");
        }

        try {
            ResponseEntity<JsonNode> response = restTemplate.getForEntity(
                    "/api/sales?startDate=2026-12-01&endDate=2026-12-10",
                    JsonNode.class);

            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
            JsonNode body = response.getBody();
            assertNotNull(body);
            String message = body.get("message").asText();
            assertEquals("Internal server error.", message);
            assertFalse(message.contains("SELECT"));
            assertFalse(message.contains("orders"));
        } finally {
            // 测试故意删表后，用与启动初始化同一套 SQL 脚本恢复数据库，避免影响后续用例
            ResourceDatabasePopulator populator = new ResourceDatabasePopulator(
                    new ClassPathResource("sql/h2/schema-h2.sql"),
                    new ClassPathResource("sql/h2/data-h2.sql"));
            populator.execute(dataSource);
        }
    }
}
