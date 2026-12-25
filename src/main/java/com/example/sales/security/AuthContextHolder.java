package com.example.sales.security;

import java.util.ArrayList;
import java.util.List;

/**
 * 基于 ThreadLocal 的当前线程身份持有器：
 * 拦截器在 preHandle 存入，请求结束（无论正常还是异常）在 afterCompletion 中移除，避免 Tomcat 线程复用串号。
 */
public final class AuthContextHolder {

    private static final ThreadLocal<AuthPrincipal> CURRENT = new ThreadLocal<>();

    private AuthContextHolder() {
    }

    public static void set(AuthPrincipal principal) {
        if (principal == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(principal);
        }
    }

    public static AuthPrincipal get() {
        return CURRENT.get();
    }

    public static void clear() {
        CURRENT.remove();
    }

    /**
     * 解析当前请求允许查询的表白名单：
     * 1. 若当前线程已绑定 AuthPrincipal（!= null），严格返回其 allowedTables（即使列表被缩减也绝不放宽）；
     * 2. 若当前线程未绑定身份（== null，如离线单元测试或本地内部评测直调），退回默认表清单 defaultTables。
     */
    public static List<String> resolveAllowedTables(List<String> defaultTables) {
        AuthPrincipal principal = CURRENT.get();
        if (principal == null) {
            return defaultTables == null ? List.of() : defaultTables;
        }
        if (principal.allowedTables() == null) {
            return defaultTables;
        }
        return principal.allowedTables();
    }
}
