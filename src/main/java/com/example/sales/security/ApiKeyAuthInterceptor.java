package com.example.sales.security;

import com.example.sales.dto.ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * HTTP API Key 认证与角色拦截器：
 * 横在 DispatcherServlet 与业务 Controller 之间，统一校验 X-API-Key（401）、
 * 管理操作角色权限（403）及 ThreadLocal 身份生命周期清理。
 */
@Component
@ConditionalOnProperty(name = "sales.auth.enabled", havingValue = "true", matchIfMissing = true)
public class ApiKeyAuthInterceptor implements HandlerInterceptor {

    public static final String API_KEY_HEADER = "X-API-Key";
    static final List<String> DEFAULT_CATALOG_TABLES = List.of("products");
    static final List<String> DEFAULT_ANALYST_TABLES = List.of("products", "orders", "order_items");
    static final List<String> DEFAULT_ADMIN_TABLES = List.of("products", "orders", "order_items");

    private final String catalogKey;
    private final String analystKey;
    private final String adminKey;
    private final ObjectMapper objectMapper;

    public ApiKeyAuthInterceptor(
            String analystKey,
            String adminKey,
            ObjectMapper objectMapper) {
        this("catalog-key-dev", analystKey, adminKey, objectMapper);
    }

    @Autowired
    public ApiKeyAuthInterceptor(
            @Value("${sales.auth.catalog-key:catalog-key-dev}") String catalogKey,
            @Value("${sales.auth.analyst-key:analyst-key-dev}") String analystKey,
            @Value("${sales.auth.admin-key:admin-key-dev}") String adminKey,
            ObjectMapper objectMapper) {
        this.catalogKey = catalogKey;
        this.analystKey = analystKey;
        this.adminKey = adminKey;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {

            String apiKey = request.getHeader(API_KEY_HEADER);
            AuthPrincipal principal = resolvePrincipal(apiKey);
            if (principal == null) {
                return writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "Missing or invalid API key.");
            }
            if (requiresAdminRole(request) && principal.role() != AuthRole.ADMIN) {
                return writeError(response, HttpServletResponse.SC_FORBIDDEN, "Admin role is required for this operation.");
            }
            AuthContextHolder.set(principal);
            return true;

    }

    @Override
    public void afterCompletion(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler,
            Exception ex) {
        AuthContextHolder.clear();
    }

    private AuthPrincipal resolvePrincipal(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            return null;
        }
        String trimmed = apiKey.trim();
        if (adminKey != null && !adminKey.isBlank() && adminKey.equals(trimmed)) {
            return new AuthPrincipal("admin", AuthRole.ADMIN, DEFAULT_ADMIN_TABLES);
        }
        if (analystKey != null && !analystKey.isBlank() && analystKey.equals(trimmed)) {
            return new AuthPrincipal("analyst", AuthRole.ANALYST, DEFAULT_ANALYST_TABLES);
        }
        if (catalogKey != null && !catalogKey.isBlank() && catalogKey.equals(trimmed)) {
            return new AuthPrincipal("catalog", AuthRole.CATALOG, DEFAULT_CATALOG_TABLES);
        }
        return null;
    }

    private boolean requiresAdminRole(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String method = request.getMethod();
        return uri != null
                && uri.startsWith("/api/preset-queries")
                && !"GET".equalsIgnoreCase(method);
    }

    private boolean writeError(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), new ErrorResponse(message));
        return false;
    }
}
