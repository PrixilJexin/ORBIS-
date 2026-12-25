package com.orbis.identity;

import static com.orbis.identity.Permission.*;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Single source of truth mapping roles to permissions. Extended as modules are added. */
public final class RolePermissions {
    private static final Map<Role, Set<Permission>> MAP = Map.of(
        Role.PLATFORM_ADMIN, EnumSet.of(PLATFORM_MANAGE),
        Role.ORG_OWNER, withoutPlatform(),
        Role.PROCUREMENT_MANAGER, EnumSet.of(ORG_READ, USER_READ, SUPPLIER_READ, SUPPLIER_WRITE, REQ_CREATE, REQ_READ, REQ_READ_ALL, PO_READ, PO_WRITE,
                APPROVAL_DECIDE, PRODUCT_READ, PRODUCT_WRITE, WAREHOUSE_READ, STOCK_READ, GOODS_READ,
                INVOICE_READ, INVOICE_WRITE, ANALYTICS_READ),
        Role.DEPARTMENT_MANAGER, EnumSet.of(ORG_READ, USER_READ, SUPPLIER_READ, REQ_CREATE, REQ_READ, REQ_READ_ALL, PO_READ, APPROVAL_DECIDE,
                PRODUCT_READ, WAREHOUSE_READ, STOCK_READ, GOODS_READ, INVOICE_READ, ANALYTICS_READ),
        Role.FINANCE_MANAGER, EnumSet.of(ORG_READ, USER_READ, AUDIT_READ, SUPPLIER_READ, REQ_READ, REQ_READ_ALL, PO_READ, APPROVAL_DECIDE,
                PRODUCT_READ, WAREHOUSE_READ, STOCK_READ, GOODS_READ,
                INVOICE_READ, INVOICE_WRITE, INVOICE_OVERRIDE, INVOICE_PAY, ANALYTICS_READ, BUDGET_MANAGE),
        Role.WAREHOUSE_MANAGER, EnumSet.of(ORG_READ, USER_READ, SUPPLIER_READ, PO_READ, REQ_CREATE, REQ_READ,
                PRODUCT_READ, WAREHOUSE_READ, WAREHOUSE_WRITE, STOCK_READ, STOCK_ADJUST, STOCK_OPERATE, GOODS_READ, GOODS_RECEIVE),
        Role.EMPLOYEE, EnumSet.of(ORG_READ, REQ_CREATE, REQ_READ, PRODUCT_READ));

    private static Set<Permission> withoutPlatform() {
        Set<Permission> all = EnumSet.allOf(Permission.class);
        all.remove(PLATFORM_MANAGE);
        return all;
    }

    private RolePermissions() {}

    public static Set<Permission> of(Set<Role> roles) {
        Set<Permission> out = new HashSet<>();
        roles.forEach(r -> out.addAll(MAP.getOrDefault(r, Set.of())));
        return out;
    }
}
