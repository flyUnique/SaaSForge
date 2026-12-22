package io.saasforge.agent.application.studio;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentStudioShellServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-17T09:00:00Z");
    private static final MetadataOwner SCOPE = MetadataOwner.tenant(22L, 11L);

    @Test
    void returnsOnlySafeDraftSummaryAndEffectivePermissions() {
        AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
        AgentDraftRepository drafts = mock(AgentDraftRepository.class);
        AgentAliasRepository aliases = mock(AgentAliasRepository.class);
        when(definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(SCOPE), 101L)).thenReturn(Optional.of(
                AgentDefinition.create(101L, SCOPE, "support", "Support", null, 7L, NOW)
        ));
        when(drafts.findSafeSummary(SCOPE, 101L)).thenReturn(Optional.of(
                new AgentDraftRepository.SafeSummary(
                        501L,
                        101L,
                        601L,
                        "{\"modelProfileCode\":\"debug-model\",\"systemInstructionDigest\":\"digest\"}",
                        602L,
                        3L,
                        "content-hash",
                        4L,
                        NOW
                )
        ));
        when(aliases.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(SCOPE), 101L, "prod")).thenReturn(Optional.of(
                new AgentAlias(
                        701L, SCOPE, 101L, "prod", 602L, AgentAliasStatus.ACTIVE,
                        7L, NOW, null, null, 1L
                )
        ));

        AgentStudioShellService.Shell shell = new AgentStudioShellService(definitions, drafts, aliases)
                .get(context(), 101L);

        assertThat(shell.draft().safeSummary())
                .containsEntry("modelProfileCode", "debug-model")
                .containsEntry("systemInstructionDigest", "digest")
                .doesNotContainKey("systemInstruction");
        assertThat(shell.published().releaseId()).isEqualTo(602L);
        assertThat(shell.permissions().canManage()).isTrue();
        assertThat(shell.permissions().canPreview()).isTrue();
        assertThat(shell.permissions().canPublish()).isFalse();
        verify(drafts, never()).find(SCOPE, 101L);
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(11L, "tenant-11", "ORGANIZATION", "Tenant 11", 0L),
                new AppContext(22L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7L, "Ada", "INTERNAL"),
                Set.of("AGENT_MANAGER"),
                Set.of("agent:definition:manage", "agent:definition:preview"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-studio",
                AuthenticationMethod.BEARER
        ).withSessionId(9001L);
    }
}
