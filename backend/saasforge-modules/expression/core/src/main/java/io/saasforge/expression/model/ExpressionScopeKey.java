package io.saasforge.expression.model;

public sealed interface ExpressionScopeKey
        permits ExpressionScopeKey.Global, ExpressionScopeKey.App, ExpressionScopeKey.Tenant {

    static ExpressionScopeKey global() {
        return new Global();
    }

    static ExpressionScopeKey app(long appId) {
        return new App(appId);
    }

    static ExpressionScopeKey tenant(long appId, long tenantId) {
        return new Tenant(appId, tenantId);
    }

    record Global() implements ExpressionScopeKey {
    }

    record App(Long appId) implements ExpressionScopeKey {
        public App {
            requirePositive(appId, "appId");
        }
    }

    record Tenant(Long appId, Long tenantId) implements ExpressionScopeKey {
        public Tenant {
            requirePositive(appId, "appId");
            requirePositive(tenantId, "tenantId");
        }
    }

    private static void requirePositive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
    }
}
