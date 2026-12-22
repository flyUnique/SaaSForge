package io.saasforge.agent.port.runtime;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExpectedCapabilityBindingTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-08-31T03:30:00Z");
    private static final String HASH = "a".repeat(64);

    @Test
    void acceptsExactAgentCapabilityIdentityWithNullableOrPositiveOwnerTenant() {
        ExpectedCapabilityBinding shared = new ExpectedCapabilityBinding(
                "AGENT_CAPABILITY",
                1,
                22L,
                null,
                6001L,
                7001L,
                "agent.test.echo",
                1,
                HASH
        );
        ExpectedCapabilityBinding tenant = new ExpectedCapabilityBinding(
                "AGENT_CAPABILITY",
                1,
                22L,
                101L,
                6001L,
                7001L,
                "agent.test.echo",
                1,
                HASH
        );

        assertThat(shared.tenantId()).isNull();
        assertThat(tenant.tenantId()).isEqualTo(101L);
        assertThat(shared.capabilityCode()).isEqualTo("agent.test.echo");
        assertThat(shared.contentHash()).isEqualTo(HASH);
    }

    @Test
    void rejectsMalformedOrNormalizedAgentCapabilityIdentity() {
        assertThatThrownBy(() -> binding("OTHER", 1, 22L, null, 6001L, 7001L, "agent.test.echo", 1, HASH))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("family");
        assertThatThrownBy(() -> binding("AGENT_CAPABILITY", 2, 22L, null, 6001L, 7001L, "agent.test.echo", 1, HASH))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("bindingVersion");
        assertThatThrownBy(() -> binding("AGENT_CAPABILITY", 1, 0L, null, 6001L, 7001L, "agent.test.echo", 1, HASH))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("appId");
        assertThatThrownBy(() -> binding("AGENT_CAPABILITY", 1, 22L, 0L, 6001L, 7001L, "agent.test.echo", 1, HASH))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tenantId");
        assertThatThrownBy(() -> binding("AGENT_CAPABILITY", 1, 22L, null, 0L, 7001L, "agent.test.echo", 1, HASH))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("capabilityId");
        assertThatThrownBy(() -> binding("AGENT_CAPABILITY", 1, 22L, null, 6001L, 0L, "agent.test.echo", 1, HASH))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("capabilityVersionId");
        assertThatThrownBy(() -> binding("AGENT_CAPABILITY", 1, 22L, null, 6001L, 7001L, " agent.test.echo ", 1, HASH))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("capabilityCode");
        assertThatThrownBy(() -> binding("AGENT_CAPABILITY", 1, 22L, null, 6001L, 7001L, "agent.test.echo", 0, HASH))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("capabilityVersion");
        assertThatThrownBy(() -> binding("AGENT_CAPABILITY", 1, 22L, null, 6001L, 7001L, "agent.test.echo", 1, "A".repeat(64)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("contentHash");
    }

    @Test
    void defaultCheckedGatewayOverloadFailsClosedWithoutCallingOrdinarySam() {
        AtomicBoolean ordinaryCalled = new AtomicBoolean(false);
        CapabilityGateway gateway = command -> {
            ordinaryCalled.set(true);
            return CapabilityResults.executed(
                    command.toolCallId(),
                    OBJECT_MAPPER.createObjectNode().put("ok", true),
                    AgentUsageDelta.of(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE)
            );
        };

        CapabilityDispatchResult result = gateway.dispatch(dispatchCommand(), validBinding());

        assertThat(result).isInstanceOfSatisfying(
                CapabilityRejected.class,
                rejected -> {
                    assertThat(rejected.toolCallId()).isEqualTo(4001L);
                    assertThat(rejected.policyCode()).isEqualTo("AGENT_CAPABILITY_BINDING_CHECK_UNSUPPORTED");
                    assertThat(rejected.safeMessage()).isEqualTo("AGENT_CAPABILITY_BINDING_CHECK_UNSUPPORTED");
                }
        );
        assertThat(ordinaryCalled).isFalse();
    }

    @Test
    void defaultCheckedGatewayOverloadRequiresExplicitCommandAndExpectedBinding() {
        CapabilityGateway gateway = command -> CapabilityResults.rejected(4001L, "ORDINARY");

        assertThatThrownBy(() -> gateway.dispatch(null, validBinding()))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("command");
        assertThatThrownBy(() -> gateway.dispatch(dispatchCommand(), null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("expected");
    }

    private static ExpectedCapabilityBinding validBinding() {
        return binding("AGENT_CAPABILITY", 1, 22L, null, 6001L, 7001L, "agent.test.echo", 1, HASH);
    }

    private static ExpectedCapabilityBinding binding(
            String family,
            int bindingVersion,
            Long appId,
            Long tenantId,
            Long capabilityId,
            Long capabilityVersionId,
            String capabilityCode,
            int capabilityVersion,
            String contentHash
    ) {
        return new ExpectedCapabilityBinding(
                family,
                bindingVersion,
                appId,
                tenantId,
                capabilityId,
                capabilityVersionId,
                capabilityCode,
                capabilityVersion,
                contentHash
        );
    }

    private static CapabilityDispatchCommand dispatchCommand() {
        return new CapabilityDispatchCommand(
                securityContext(),
                1001L,
                2001L,
                3001L,
                4001L,
                5001L,
                "agent.test.echo",
                1,
                OBJECT_MAPPER.createObjectNode(),
                NOW.plusSeconds(60),
                "agent-run:22:1001:tool:4001"
        );
    }

    private static SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(101L, "tenant-101", "BUSINESS", "Tenant 101", 1L),
                new AppContext(22L, "app-22", "App 22", 1L),
                Set.of(101L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of("agent-user"),
                Set.of("agent:test:execute"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER,
                9001L
        );
    }
}
