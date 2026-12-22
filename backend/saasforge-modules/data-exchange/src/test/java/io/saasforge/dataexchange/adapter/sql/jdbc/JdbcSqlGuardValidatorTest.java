package io.saasforge.dataexchange.adapter.sql.jdbc;

import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.security.DataScopeType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcSqlGuardValidatorTest {

    private static final String POLICY_DIGEST = "a".repeat(64);
    private final JdbcSqlGuardValidator validator = new JdbcSqlGuardValidator(
            DataScopeGuardProfileRegistry.firstPhase()
    );

    @Test
    void acceptsTenantAndCompleteOrScopeUnionForEveryProtectedAlias() {
        String sql = """
                select o.id as record_id
                from reporting.record_fact o
                join reporting.record_line l on l.record_id = o.id
                where o.tenant_id = :__tenantId
                  and l.tenant_id = :__tenantId
                  and (o.org_id = any(:__orgIds) or o.owner_id = :__principalId)
                  and (l.org_id = any(:__orgIds) or l.owner_id = :__principalId)
                """;

        assertThat(validator.validate(sql, contract(
                Set.of(DataScopeType.DEPARTMENT, DataScopeType.SELF),
                "reporting.record_fact",
                "reporting.record_line"
        )).valid()).isTrue();
    }

    @Test
    void rejectsAnUnguardedProtectedJoinEvenWhenParameterNamesArePresentElsewhere() {
        String sql = """
                select o.id as record_id
                from reporting.record_fact o
                join reporting.record_line l on l.record_id = o.id
                where o.tenant_id = :__tenantId
                  and l.tenant_id = :__tenantId
                  and (o.org_id = any(:__orgIds) or o.owner_id = :__principalId)
                  and :__orgIds is not null
                  and :__principalId is not null
                """;

        assertThat(validator.validate(sql, contract(
                Set.of(DataScopeType.DEPARTMENT, DataScopeType.SELF),
                "reporting.record_fact",
                "reporting.record_line"
        )).valid()).isFalse();
    }

    @Test
    void rejectsIncompleteDuplicateAndWidenedScopeUnions() {
        QuerySecurityScopeContract contract = contract(
                Set.of(DataScopeType.DEPARTMENT, DataScopeType.SELF),
                "reporting.record_fact"
        );

        assertThat(validator.validate("""
                select r.id from reporting.record_fact r
                where r.tenant_id = :__tenantId and r.org_id = any(:__orgIds)
                """, contract).valid()).isFalse();
        assertThat(validator.validate("""
                select r.id from reporting.record_fact r
                where r.tenant_id = :__tenantId
                  and (r.org_id = any(:__orgIds) or r.org_id = any(:__orgIds))
                """, contract).valid()).isFalse();
        assertThat(validator.validate("""
                select r.id from reporting.record_fact r
                where r.tenant_id = :__tenantId
                  and (r.org_id = any(:__orgIds) or r.owner_id = :__principalId or r.is_public)
                """, contract).valid()).isFalse();
    }

    @Test
    void rejectsAssignedOwnershipWithoutARegisteredGuardImplementation() {
        assertThat(validator.validate("""
                select r.id from reporting.record_fact r
                where r.tenant_id = :__tenantId and r.owner_id = :__principalId
                """, contract(Set.of(DataScopeType.ASSIGNED), "reporting.record_fact")).valid())
                .isFalse();
    }

    @Test
    void rejectsWrongOwnershipColumnWrongParameterAndBypassableOrTenantGuard() {
        QuerySecurityScopeContract contract = contract(
                Set.of(DataScopeType.DEPARTMENT),
                "reporting.record_fact"
        );

        assertThat(validator.validate("""
                select o.id from reporting.record_fact o
                where o.tenant_id = :__tenantId and o.department_id = any(:__orgIds)
                """, contract).valid()).isFalse();
        assertThat(validator.validate("""
                select o.id from reporting.record_fact o
                where o.tenant_id = :__tenantId and o.org_id = any(:orgIds)
                """, contract).valid()).isFalse();
        assertThat(validator.validate("""
                select o.id from reporting.record_fact o
                where (o.tenant_id = :__tenantId and o.org_id = any(:__orgIds)) or o.is_public
                """, contract).valid()).isFalse();
    }

    @Test
    void allBranchStillRequiresTenantGuardForEveryProtectedAlias() {
        QuerySecurityScopeContract contract = contract(
                Set.of(DataScopeType.ALL),
                "reporting.record_fact"
        );

        assertThat(validator.validate("""
                select o.id from reporting.record_fact o
                where o.tenant_id = :__tenantId and :__allScope = true
                """, contract).valid()).isTrue();
        assertThat(validator.validate("""
                select o.id from reporting.record_fact o where :__allScope = true
                """, contract).valid()).isFalse();
    }

    @Test
    void selfScopeRequiresAliasOwnerPredicateAndTrustedPrincipalParameter() {
        QuerySecurityScopeContract contract = contract(
                Set.of(DataScopeType.SELF),
                "reporting.record_fact"
        );

        assertThat(validator.validate("""
                select o.id from reporting.record_fact o
                where o.tenant_id = :__tenantId and o.owner_id = :__principalId
                """, contract).valid()).isTrue();
        assertThat(validator.validate("""
                select o.id from reporting.record_fact o
                where o.tenant_id = :__tenantId and :__principalId = :__principalId
                """, contract).valid()).isFalse();
    }

    @Test
    void rejectsQueriesThatDoNotUseEveryDeclaredProtectedRelationOrRegisteredProfile() {
        QuerySecurityScopeContract contract = contract(
                Set.of(DataScopeType.ALL),
                "reporting.record_fact",
                "reporting.record_line"
        );

        assertThat(validator.validate("""
                select o.id from reporting.record_fact o
                where o.tenant_id = :__tenantId and :__allScope = true
                """, contract).valid()).isFalse();
    }

    @Test
    void rejectsUnguardedRepeatedProtectedOccurrenceInsideParenthesizedJoinTree() {
        String sql = """
                select o.id
                from reporting.record_fact o
                join (
                    reporting.record_fact hidden
                    join reporting.record_line l on l.record_id = hidden.id
                ) on hidden.id = o.id
                where o.tenant_id = :__tenantId
                  and o.org_id = any(:__orgIds)
                """;

        assertThat(validator.validate(sql, contract(
                Set.of(DataScopeType.DEPARTMENT),
                "reporting.record_fact"
        )).valid()).isFalse();
    }

    @Test
    void acceptsEveryDistinctProtectedOccurrenceInParenthesizedAndNestedSelectScopes() {
        String parenthesizedJoin = """
                select o.id
                from reporting.record_fact o
                join (
                    reporting.record_fact nested_record
                    join reporting.record_line l on l.record_id = nested_record.id
                ) on nested_record.id = o.id
                where o.tenant_id = :__tenantId
                  and nested_record.tenant_id = :__tenantId
                  and o.org_id = any(:__orgIds)
                  and nested_record.org_id = any(:__orgIds)
                """;
        String nestedSelect = """
                select outer_record.id
                from reporting.record_fact outer_record
                where outer_record.tenant_id = :__tenantId
                  and outer_record.org_id = any(:__orgIds)
                  and exists (
                      select 1
                      from reporting.record_fact inner_record
                      where inner_record.tenant_id = :__tenantId
                        and inner_record.org_id = any(:__orgIds)
                        and inner_record.id = outer_record.id
                  )
                """;
        QuerySecurityScopeContract contract = contract(
                Set.of(DataScopeType.DEPARTMENT),
                "reporting.record_fact"
        );

        assertThat(validator.validate(parenthesizedJoin, contract).valid()).isTrue();
        assertThat(validator.validate(nestedSelect, contract).valid()).isTrue();
    }

    @Test
    void rejectsUnguardedProtectedOccurrenceInNestedSelectScope() {
        QuerySecurityScopeContract contract = contract(
                Set.of(DataScopeType.DEPARTMENT),
                "reporting.record_fact"
        );

        assertThat(validator.validate("""
                select outer_record.id
                from reporting.record_fact outer_record
                where outer_record.tenant_id = :__tenantId
                  and outer_record.org_id = any(:__orgIds)
                  and exists (
                      select 1
                      from reporting.record_fact hidden_record
                      where hidden_record.id = outer_record.id
                  )
                """, contract).valid()).isFalse();
    }

    @Test
    void rejectsDuplicateOrCollidingAliasesWithinASelectScope() {
        QuerySecurityScopeContract contract = contract(
                Set.of(DataScopeType.DEPARTMENT),
                "reporting.record_fact"
        );

        assertThat(validator.validate("""
                select o.id
                from reporting.record_fact o
                join reporting.record_fact o on o.id = o.id
                where o.tenant_id = :__tenantId
                  and o.org_id = any(:__orgIds)
                """, contract).valid()).isFalse();
        assertThat(validator.validate("""
                select collision.id
                from reporting.record_fact collision
                join reporting.record_line collision on collision.record_id = collision.id
                where collision.tenant_id = :__tenantId
                  and collision.org_id = any(:__orgIds)
                """, contract).valid()).isFalse();
        assertThat(validator.validate("""
                select O.id
                from reporting.record_fact O
                join reporting.record_fact o on o.id = O.id
                where O.tenant_id = :__tenantId
                  and o.tenant_id = :__tenantId
                  and O.org_id = any(:__orgIds)
                  and o.org_id = any(:__orgIds)
                """, contract).valid()).isFalse();
        assertThat(validator.validate("""
                select "".id
                from reporting.record_fact ""
                where "".tenant_id = :__tenantId
                  and "".org_id = any(:__orgIds)
                """, contract).valid()).isFalse();
    }

    @Test
    void rejectsUnsupportedOrAmbiguousFromItemsFailClosed() {
        QuerySecurityScopeContract contract = contract(
                Set.of(DataScopeType.DEPARTMENT),
                "reporting.record_fact"
        );

        assertThat(validator.validate("""
                select o.id
                from reporting.record_fact o
                join generate_series(1, 2) generated on true
                where o.tenant_id = :__tenantId
                  and o.org_id = any(:__orgIds)
                """, contract).valid()).isFalse();
        assertThat(validator.validate("""
                select grouped.id
                from (
                    reporting.record_fact o
                    join reporting.record_line l on l.record_id = o.id
                ) grouped
                where grouped.tenant_id = :__tenantId
                  and grouped.org_id = any(:__orgIds)
                """, contract).valid()).isFalse();
        assertThat(validator.validate("""
                select o.id
                from reporting.record_fact o
                join (select 1 as id union all values (2)) unsupported on true
                where o.tenant_id = :__tenantId
                  and o.org_id = any(:__orgIds)
                """, contract).valid()).isFalse();
    }

    private static QuerySecurityScopeContract contract(
            Set<DataScopeType> types,
            String... protectedRelations
    ) {
        return new QuerySecurityScopeContract(
                "record:record",
                1,
                QueryScopeEnforcementMode.SQL_GUARD,
                types,
                List.of(protectedRelations),
                POLICY_DIGEST,
                Set.of(),
                "first-phase-v1"
        );
    }
}
