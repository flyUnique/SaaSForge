package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Objects;

public final class AgentRuntimePersistenceSupport {

    private static final int MAX_PAGE_SIZE = 500;

    private AgentRuntimePersistenceSupport() {
    }

    public static AgentRuntimeScope requireScope(AgentRuntimeScope scope) {
        return Objects.requireNonNull(scope, "scope must not be null");
    }

    public static Long requirePositive(Long value, String field) {
        if (value == null || value <= 0L) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    public static long requireNonNegative(long value, String field) {
        if (value < 0L) {
            throw new IllegalArgumentException(field + " must be non-negative");
        }
        return value;
    }

    public static int requireNonNegative(int value, String field) {
        if (value < 0) {
            throw new IllegalArgumentException(field + " must be non-negative");
        }
        return value;
    }

    public static int requirePositive(int value, String field) {
        if (value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    public static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    public static int capLimit(int limit) {
        return Math.min(requirePositive(limit, "limit"), MAX_PAGE_SIZE);
    }

    public static void requireActiveTransaction(String action) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(action + " requires an active transaction");
        }
    }

    public static boolean isConstraint(DuplicateKeyException exception, String constraintName) {
        Objects.requireNonNull(exception, "exception must not be null");
        String requiredName = requireText(constraintName, "constraintName");
        Throwable cursor = exception;
        while (cursor != null) {
            String message = cursor.getMessage();
            if (message != null && message.contains(requiredName)) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }
}
