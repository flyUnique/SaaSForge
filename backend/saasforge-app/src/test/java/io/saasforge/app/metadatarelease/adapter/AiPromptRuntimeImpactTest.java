package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.ai.application.AiPromptInstallationService;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.port.AiModelDeploymentRevisionPort;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamPermissionBindingCatalog;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import java.math.BigDecimal;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AiPromptRuntimeImpactTest {
    private final AiPromptMetadataContributor contributor = new AiPromptMetadataContributor(
            mock(AiPromptInstallationService.class), mock(AiPromptPortableArtifactExporter.class),
            mock(InstallationMaterialRepository.class), mock(AiModelProfileRegistry.class),
            mock(AiModelProfileCapabilityResolver.class), mock(AiModelDeploymentRevisionPort.class),
            mock(IamPermissionBindingCatalog.class), mock(IamAuthenticationService.class), mock(IamAppRepository.class),
            new PortableArtifactJson(), Clock.systemUTC(), mock(io.saasforge.ai.port.AiModelProfileCatalogRepository.class));

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void firstInstallationDistinguishesAnAbsentUseCaseFromARealDisabledUseCase(boolean proposedEnabled) {
        var impact = contributor.installedImpact(new AiPromptInstallationService.Projection(null, null, null), content(proposedEnabled));
        assertThat(impact.status()).isEqualTo(RuntimeImpact.Status.KNOWN);
        assertThat(impact.effects()).containsExactly(new RuntimeImpact.Effect(RuntimeImpact.Field.ENABLED,
                new RuntimeImpact.AbsentValue(), new RuntimeImpact.BooleanValue(proposedEnabled)));
        assertThat(impact.available()).isTrue();
    }

    @Test
    void restorationToAnAbsentUseCaseDoesNotInventDisabledConfiguration() {
        var impact = contributor.projectedImpact(published(true), new AiPromptInstallationService.Projection(null, null, null));
        assertThat(impact.effects()).containsExactly(new RuntimeImpact.Effect(RuntimeImpact.Field.ENABLED,
                new RuntimeImpact.BooleanValue(true), new RuntimeImpact.AbsentValue()));
    }

    @Test
    void preservesTheActualEnableFlagOfPublishedAndUnpublishedConfiguration() {
        var unpublished = new AiPromptInstallationService.Projection(null,
                new AiPromptInstallationService.UnpublishedConfiguration(content(false).useCase(), 1), "model-digest");
        assertThat(contributor.installedImpact(unpublished, content(true)).effects()).containsExactly(
                new RuntimeImpact.Effect(RuntimeImpact.Field.ENABLED, new RuntimeImpact.BooleanValue(false), new RuntimeImpact.BooleanValue(true)));
        assertThat(contributor.projectedImpact(published(true), unpublished).effects()).containsExactly(
                new RuntimeImpact.Effect(RuntimeImpact.Field.ENABLED, new RuntimeImpact.BooleanValue(true), new RuntimeImpact.BooleanValue(false)));
        assertThat(contributor.installedImpact(published(false), content(true)).effects()).containsExactly(
                new RuntimeImpact.Effect(RuntimeImpact.Field.ENABLED, new RuntimeImpact.BooleanValue(false), new RuntimeImpact.BooleanValue(true)));
    }

    private static AiPromptInstallationService.Projection published(boolean enabled) {
        return new AiPromptInstallationService.Projection(content(enabled), null, "model-digest");
    }

    private static AiPromptInstallationService.Content content(boolean enabled) {
        return new AiPromptInstallationService.Content(new AiPromptInstallationService.UseCaseDefinition(
                "prompt", AiExecutionMode.SYNC, false, null, "model", enabled),
                new AiPromptInstallationService.PromptDefinition("System", "User", "{}", "{}", BigDecimal.ZERO, 100));
    }
}
