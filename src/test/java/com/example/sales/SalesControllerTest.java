package com.example.sales;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 启动完整 Spring Boot + 内嵌 Tomcat + H2，发真实 HTTP 请求验证 GET /api/sales 的 200 / 400 / 500 契约。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SalesControllerTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @BeforeEach
    void restoreSalesWebDatabase() throws SQLException {
        String jdbcUrl = H2SalesDatabase.memoryUrl("sales_web");
        H2SalesDatabase.resetSchema(jdbcUrl, "sa", "");
        H2SalesDatabase.seedDefaultData(jdbcUrl, "sa", "");
    }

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
    void returns500WithoutLeakingSqlDetailsWhenDatabaseFails() throws SQLException {
        String jdbcUrl = H2SalesDatabase.memoryUrl("sales_web");
        try (Connection conn = DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("DROP TABLE order_items");
            stmt.execute("DROP TABLE orders");
        }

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
    }
}
