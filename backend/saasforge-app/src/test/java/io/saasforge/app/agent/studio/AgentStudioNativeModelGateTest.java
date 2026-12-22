package io.saasforge.app.agent.studio;


import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.studio.AgentDraftMaterializationService;
import io.saasforge.agent.application.studio.AgentStudioPublishService;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.Optional;
import java.util.Set;

class AgentStudioNativeModelGateTest {
    @Test
    void previewRejectsAnUnsupportedProfileBeforeCreatingAnyRun() {
        var fixture = new Fixture();
        var submissions = mock(AgentRunSubmissionService.class);
        var preview =
                new AgentPreviewService(
                        fixture.materialization,
                        submissions,
                        fixture.releases,
                        Clock.systemUTC(),
                        (context, code, required) -> {
                            throw unsupported();
                        },
                        TransactionOperations.withoutTransaction());
        assertThatThrownBy(
                        () ->
                                preview.preview(
                                        fixture.context,
                                        1L,
                                        1L,
                                        null,
                                        "request",
                                        new tools.jackson.databind.json.JsonMapper().createObjectNode()))
                .hasMessage("AGENT_MODEL_PROFILE_UNSUPPORTED");
        verifyNoInteractions(submissions);
    }

    @Test
    void publishingAnAlreadyActiveReleaseRevalidatesBeforeMovingOrReplayingTheAlias() {
        var fixture = new Fixture();
        var definitions = mock(AgentDefinitionService.class);
        var aliases = mock(AgentAliasRepository.class);
        doThrow(unsupported())
                .when(definitions)
                .requireCompatibleModel(fixture.context, fixture.content);
        var publish =
                new AgentStudioPublishService(
                        fixture.materialization,
                        definitions,
                        fixture.releases,
                        aliases,
                        TransactionOperations.withoutTransaction());
        assertThatThrownBy(
                        () ->
                                publish.publish(
                                        fixture.context,
                                        1L,
                                        new AgentStudioPublishService.PublishDraft(
                                                1, "prod", 0, "key")))
                .hasMessage("AGENT_MODEL_PROFILE_UNSUPPORTED");
        verifyNoInteractions(aliases);
    }

    private static ApplicationException unsupported() {
        return new ApplicationException(
                ErrorType.BUSINESS,
                "AGENT_MODEL_PROFILE_UNSUPPORTED",
                "AGENT_MODEL_PROFILE_UNSUPPORTED");
    }

    private static final class Fixture {
        final SecurityContext context = mock(SecurityContext.class);
        final AgentReleaseRepository releases = mock(AgentReleaseRepository.class);
        final AgentDraftMaterializationService materialization =
                mock(AgentDraftMaterializationService.class);
        final AgentReleaseContent content = mock(AgentReleaseContent.class);

        Fixture() {
            when(context.appId()).thenReturn(11L);
            when(context.tenantId()).thenReturn(22L);
            var release = mock(AgentRelease.class);
            when(release.content()).thenReturn(content);
            when(release.status()).thenReturn(AgentReleaseStatus.ACTIVE);
            when(content.modelProfileCode()).thenReturn("native");
            when(content.requiredProviderCapabilities()).thenReturn(Set.of());
            when(releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(11L, 22L)), 2L))
                    .thenReturn(Optional.of(release));
            when(materialization.materialize(context, 1L, 1L))
                    .thenReturn(
                            new AgentDraftMaterializationService.MaterializedRelease(
                                    2L, 1, "hash", 1, true));
        }
    }
}
