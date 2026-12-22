package io.saasforge.app.agent.schedule;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class JdbcAgentScheduleBindingRepositoryTest {

    private static final Instant CREATED_AT = Instant.parse("2026-09-17T12:00:00Z");
    private static final Instant UPDATED_AT = Instant.parse("2026-09-17T12:01:00Z");
    private static final String DIGEST = "a".repeat(64);

    @Test
    void convertsInstantsToSqlTimestampsOnInsert() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
        AgentScheduleBinding binding = new AgentScheduleBinding(
                11L,
                new AgentRuntimeScope(22L, 33L),
                44L,
                55L,
                "prod",
                new AgentStoredPayload("{}", DIGEST),
                json.createObjectNode().put("kind", "agent-schedule"),
                new AgentRunIdentitySnapshot(
                        33L, "test-app", "Test app", 1L, 22L, PrincipalType.SYS_USER, 66L,
                        AuthenticationMethod.BEARER, 77L, "trace-1", DIGEST, DIGEST, DIGEST, DIGEST
                ),
                PrincipalType.SYS_USER,
                66L,
                PrincipalType.SYS_USER,
                66L,
                CREATED_AT,
                UPDATED_AT,
                0L
        );

        var repository = new JdbcAgentScheduleBindingRepository(jdbc, json);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> repository.insert(binding))
                .isInstanceOf(io.saasforge.agent.core.scope.AgentMetadataNotFoundException.class);
        org.mockito.Mockito.when(jdbc.queryForList(anyString(), org.mockito.Mockito.eq("prod"),
                org.mockito.Mockito.eq(33L), org.mockito.Mockito.eq(22L), org.mockito.Mockito.eq(55L)))
                .thenReturn(java.util.List.of(java.util.Map.of("id", 55L)));
        repository.insert(binding);

        ArgumentCaptor<Object[]> parameters = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(anyString(), parameters.capture());
        assertThat(parameters.getValue()).hasSize(28);
        assertThat(parameters.getValue()[25]).isEqualTo(Timestamp.from(CREATED_AT));
        assertThat(parameters.getValue()[26]).isEqualTo(Timestamp.from(UPDATED_AT));
    }
}
