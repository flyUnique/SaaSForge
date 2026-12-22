package io.saasforge.dataexchange.adapter.sql.jdbc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NamedParameterSqlTest {

    @Test
    void replacesOnlyParametersOutsideLiteralsQuotedIdentifiersDollarBodiesAndComments() {
        String sql = """
                select ':literal' as literal_value,
                       ":quoted" as quoted_value,
                       $body$:dollar$body$ as dollar_value
                from reporting.record c
                where c.status = :status /* :block */
                  and c.note <> '-- :line'
                -- :comment
                """;

        NamedParameterSql compiled = NamedParameterSql.compile(
                sql,
                Set.of("status"),
                Set.of()
        );

        assertThat(compiled.jdbcSql()).isEqualTo(sql.replace("c.status = :status", "c.status = ?"));
        assertThat(compiled.parameterNames()).containsExactly("status");
    }

    @Test
    void preservesCastsAndOperatorsAndRetainsRepeatedBindOrder() {
        NamedParameterSql compiled = NamedParameterSql.compile(
                "select c.id from reporting.record c "
                        + "where c.id=:id::bigint and c.payload @> :payload::jsonb "
                        + "and c.tags ?| array['a'] and c.status=:id",
                Set.of("id", "payload"),
                Set.of()
        );

        assertThat(compiled.jdbcSql()).isEqualTo(
                "select c.id from reporting.record c "
                        + "where c.id=?::bigint and c.payload @> ?::jsonb "
                        + "and c.tags ?| array['a'] and c.status=?"
        );
        assertThat(compiled.parameterNames()).containsExactly("id", "payload", "id");
    }

    @Test
    void escapesSingleJsonExistenceOperatorWithoutTreatingItAsAPositionalParameter() {
        NamedParameterSql compiled = NamedParameterSql.compile(
                "select c.payload ? 'key' as has_key from reporting.record c "
                        + "where c.payload ? :lookupKey and c.status=:status",
                Set.of("lookupKey", "status"),
                Set.of()
        );

        assertThat(compiled.jdbcSql()).isEqualTo(
                "select c.payload ?? 'key' as has_key from reporting.record c "
                        + "where c.payload ?? ? and c.status=?"
        );
        assertThat(compiled.parameterNames()).containsExactly("lookupKey", "status");
    }

    @Test
    void permitsOnlyExplicitlyTrustedReservedParameters() {
        assertThatThrownBy(() -> NamedParameterSql.compile(
                "select :__tenantId as tenant_id",
                Set.of("__tenantId"),
                Set.of()
        )).isInstanceOf(IllegalArgumentException.class);

        NamedParameterSql compiled = NamedParameterSql.compile(
                "select :__tenantId as tenant_id",
                Set.of(),
                Set.of("__tenantId")
        );
        assertThat(compiled.parameterNames()).containsExactly("__tenantId");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "select :unknown as value",
            "select :9invalid as value",
            "select : as value",
            "select :valid-name as value",
            "select ? as value",
            "select :::text as value",
            "select :__unknown as value"
    })
    void rejectsUnknownMalformedPositionalOrUntrustedReservedParameters(String sql) {
        assertThatThrownBy(() -> NamedParameterSql.compile(
                sql,
                Set.of("valid"),
                Set.of("__tenantId")
        )).isInstanceOf(IllegalArgumentException.class);
    }
}
