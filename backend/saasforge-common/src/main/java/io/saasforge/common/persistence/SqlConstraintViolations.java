package io.saasforge.common.persistence;

import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;

/** Match a specific database invariant; never turn every primary-key or unique violation into the same business error. */
public final class SqlConstraintViolations {
    private SqlConstraintViolations() {
    }

    public static boolean isUniqueConstraint(Throwable failure, String constraint) {
        if (constraint == null || !constraint.matches("[a-z][a-z0-9_]*")) {
            throw new IllegalArgumentException("constraint name is invalid");
        }
        var visited = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
            if (cause instanceof SQLException sql && "23505".equals(sql.getSQLState())
                    && sql.getMessage() != null && sql.getMessage().contains("\"" + constraint + "\"")) {
                return true;
            }
        }
        return false;
    }
}
