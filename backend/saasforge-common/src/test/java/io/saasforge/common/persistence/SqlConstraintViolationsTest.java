package io.saasforge.common.persistence;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

class SqlConstraintViolationsTest {
    @Test
    void matchesOnlyTheNamedUniqueConstraintThroughWrapperCauses() {
        var duplicate = new IllegalStateException(new SQLException(
                "duplicate key violates unique constraint \"uk_credential_scope_code\"", "23505"));
        assertThat(SqlConstraintViolations.isUniqueConstraint(duplicate, "uk_credential_scope_code")).isTrue();
        assertThat(SqlConstraintViolations.isUniqueConstraint(duplicate, "credential_pkey")).isFalse();
        assertThat(SqlConstraintViolations.isUniqueConstraint(new SQLException(
                "check constraint \"uk_credential_scope_code\"", "23514"), "uk_credential_scope_code")).isFalse();
        assertThat(SqlConstraintViolations.isUniqueConstraint(new SQLException(
                "duplicate key violates unique constraint \"uk_credential_scope_code_other\"", "23505"),
                "uk_credential_scope_code")).isFalse();
    }
}
