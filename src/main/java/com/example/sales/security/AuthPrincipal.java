package com.example.sales.security;

import java.util.List;

/**
 * 当前已认证调用方身份对象：封装调用方标识、角色及允许访问的表白名单。
 */
public record AuthPrincipal(
        String clientId,
        AuthRole role,
        List<String> allowedTables
) {
    public AuthPrincipal {
        allowedTables = allowedTables == null ? List.of() : List.copyOf(allowedTables);
    }
}
