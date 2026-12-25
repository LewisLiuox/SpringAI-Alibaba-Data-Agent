package com.example.sales.security;

/**
 * 系统访问角色：
 * CATALOG 仅可对商品目录表（products）做只读与智能查询；
 * ANALYST 具备全部销量业务表（products / orders / order_items）的只读与智能分析权限；
 * ADMIN 额外具备预设查询配置的增删改与全量重置管理权限。
 */
public enum AuthRole {
    CATALOG,
    ANALYST,
    ADMIN
}
