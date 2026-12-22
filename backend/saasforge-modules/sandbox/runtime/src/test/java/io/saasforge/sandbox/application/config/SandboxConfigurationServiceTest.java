package io.saasforge.sandbox.application.config;

import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProfileCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProviderRouteCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishTemplateCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxConfigActor;
import io.saasforge.sandbox.core.runtime.SandboxProviderUnavailableException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.provider.SandboxProvider;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SandboxConfigurationServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-04T07:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String TEMPLATE_SNAPSHOT =
            "{\"runtimeContract\":\"saasforge-sandbox-runtime-v1\",\"runtimeFamily\":\"PYTHON\"}";
    private static final String TEMPLATE_DIGEST = "sha256:" + "a".repeat(64);

    private final SandboxConfigurationRepository repository = mock(SandboxConfigurationRepository.class);
    private final AtomicLong ids = new AtomicLong(7000L);
    private final SandboxProviderRegistry providers = mock(SandboxProviderRegistry.class);
    private final SandboxProvider provider = mock(SandboxProvider.class);
    private final SandboxProviderBinding binding = mock(SandboxProviderBinding.class);
    private final SandboxConfigurationService service = new SandboxConfigurationService(
            repository,
            ids::incrementAndGet,
            CLOCK,
            providers,
            transactions()
    );

    @BeforeEach
    void configureProvider() {
        when(repository.lockTemplate(any(), any(), org.mockito.ArgumentMatchers.anyString(), anyInt()))
                .thenAnswer(call -> repository.findTemplate(call.getArgument(0),call.getArgument(1),call.getArgument(2),call.getArgument(3)));
        when(binding.provider()).thenReturn(provider);
        when(binding.providerCode()).thenReturn("fake");
        when(binding.protocolVersion()).thenReturn("v1");
        when(providers.require("fake", "v1")).thenReturn(binding);
        when(provider.providerCode()).thenReturn("fake");
        when(provider.allowedRouteScopes()).thenReturn(Set.of(MetadataScope.APP, MetadataScope.GLOBAL));
        when(provider.routeFields()).thenReturn(List.of());
        when(provider.initialRouteSnapshot()).thenReturn("{}");
        when(providers.require("missing", "v1"))
                .thenThrow(new SandboxProviderUnavailableException("missing"));
    }

    @Test
    void validatesCompleteDefinitionsWithoutWritingOrConsumingPublicationIds() {
        var template = templateRow(MetadataScope.GLOBAL, null, "python-worker", 1, TEMPLATE_DIGEST, true);
        when(repository.findTemplate(MetadataScope.GLOBAL, null, "python-worker", 1)).thenReturn(Optional.of(template));
        var templateDefinition = service.validateTemplateDefinition(new PublishTemplateCommand(
                201L, MetadataScope.APP, "dry-template", 3, TEMPLATE_SNAPSHOT, true, 0L, actor(903L)));
        var profileDefinition = service.validateProfileDefinition(new PublishProfileCommand(
                201L, MetadataScope.APP, "dry-profile", 3, 600L, false, true, true, 0L, actor(903L)));
        var routeDefinition = service.validateProviderRouteDefinition(routeCommand(MetadataScope.APP, MetadataScope.GLOBAL, true, 0L));
        assertThat(templateDefinition.appId()).isEqualTo(201L);
        assertThat(templateDefinition.templateSnapshot()).isEqualTo(TEMPLATE_SNAPSHOT);
        assertThat(profileDefinition.ttlSeconds()).isEqualTo(600L);
        assertThat(profileDefinition.backgroundProcessAllowed()).isTrue();
        assertThat(routeDefinition.templateDigest()).isEqualTo(TEMPLATE_DIGEST);
        assertThat(routeDefinition.routeSnapshot()).isEqualTo("{}");
        assertThat(ids.get()).isEqualTo(7000L);
        verify(repository, never()).upsertTemplate(any(), any());
        verify(repository, never()).upsertProfile(any(), any());
        verify(repository, never()).upsertProviderRoute(any(), any());
    }
    @Test
    void rejectsMissingScopeInsteadOfDefaultingGlobal() {
        assertThatThrownBy(() -> service.publishTemplate(new PublishTemplateCommand(
                201L, null, "python-worker", 1, TEMPLATE_SNAPSHOT, true, null, actor(901L)
        ))).isInstanceOf(NullPointerException.class)
                .hasMessageContaining("scope");

        verifyNoInteractions(repository);
    }

    @Test
    void canonicalizesTemplateAndTogglingEnabledPreservesDigestAndContent() {
        when(repository.upsertTemplate(any(), isNull()))
                .thenAnswer(invocation -> templateRow(invocation.getArgument(0), 0L));

        var created = service.publishTemplate(new PublishTemplateCommand(
                201L,
                MetadataScope.GLOBAL,
                "python-worker",
                1,
                "{\"runtimeFamily\":\"PYTHON\",\"runtimeContract\":\"saasforge-sandbox-runtime-v1\"}",
                true,
                null,
                actor(901L)
        ));
        SandboxConfigurationRepository.SandboxTemplateDraft first = capturedTemplateDraft();

        when(repository.findTemplate(MetadataScope.GLOBAL, null, "python-worker", 1))
                .thenReturn(Optional.of(templateRow(first, 0L)));
        when(repository.upsertTemplate(any(), eq(0L)))
                .thenAnswer(invocation -> templateRow(invocation.getArgument(0), 1L));

        var disabled = service.publishTemplate(new PublishTemplateCommand(
                201L, MetadataScope.GLOBAL, "python-worker", 1, TEMPLATE_SNAPSHOT,
                false, 0L, actor(901L)
        ));

        assertThat(created.templateSnapshot()).isEqualTo(TEMPLATE_SNAPSHOT);
        assertThat(disabled.digest()).isEqualTo(created.digest());
        assertThat(disabled.templateSnapshot()).isEqualTo(created.templateSnapshot());
        assertThat(disabled.enabled()).isFalse();
    }

    @Test
    void rejectsContentChangeWithinExistingProfileVersion() {
        SandboxConfigurationRepository.SandboxProfileRow existing = profileRow(
                MetadataScope.APP, 201L, "balanced", 1, 600L, false, false, true, 3L
        );
        when(repository.findProfile(MetadataScope.APP, 201L, "balanced", 1))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.publishProfile(new PublishProfileCommand(
                201L, MetadataScope.APP, "balanced", 1, 900L, false, false,
                true, 3L, actor(902L)
        ))).isInstanceOf(SandboxConfigurationContentConflictException.class)
                .hasMessageContaining("新版本");

        verify(repository, never()).upsertProfile(any(), any());
    }

    @Test
    void profileEnabledToggleKeepsDigest() {
        when(repository.upsertProfile(any(), isNull()))
                .thenAnswer(invocation -> profileRow(invocation.getArgument(0), 0L));

        var created = service.publishProfile(new PublishProfileCommand(
                201L, MetadataScope.APP, "balanced", 1, 600L, false, false,
                true, null, actor(902L)
        ));
        SandboxConfigurationRepository.SandboxProfileDraft first = capturedProfileDraft();
        when(repository.findProfile(MetadataScope.APP, 201L, "balanced", 1))
                .thenReturn(Optional.of(profileRow(first, 0L)));
        when(repository.upsertProfile(any(), eq(0L)))
                .thenAnswer(invocation -> profileRow(invocation.getArgument(0), 1L));

        var disabled = service.publishProfile(new PublishProfileCommand(
                201L, MetadataScope.APP, "balanced", 1, 600L, false, false,
                false, 0L, actor(902L)
        ));

        assertThat(disabled.digest()).isEqualTo(created.digest());
        assertThat(disabled.enabled()).isFalse();
    }

    @Test
    void appRoutePinsVisibleGlobalTemplateDigest() {
        SandboxConfigurationRepository.SandboxTemplateRow template = templateRow(
                MetadataScope.GLOBAL, null, "python-worker", 1, TEMPLATE_DIGEST, true
        );
        when(repository.findTemplate(MetadataScope.GLOBAL, null, "python-worker", 1))
                .thenReturn(Optional.of(template));
        when(repository.upsertProviderRoute(any(), isNull()))
                .thenAnswer(invocation -> providerRouteRow(invocation.getArgument(0), 0L));

        var route = service.publishProviderRoute(routeCommand(
                MetadataScope.APP, MetadataScope.GLOBAL, true, null
        ));

        assertThat(route.templateScope()).isEqualTo(MetadataScope.GLOBAL);
        assertThat(route.templateAppId()).isNull();
        assertThat(route.templateCode()).isEqualTo("python-worker");
        assertThat(route.templateDigest()).isEqualTo(TEMPLATE_DIGEST);
        assertThat(route.routeDigest()).matches("sha256:[0-9a-f]{64}");
        verify(provider).validateRouteConfiguration(any(), eq("{}"));
    }

    @Test
    void globalRouteRejectsAppTemplateBeforeProviderValidation() {
        assertThatThrownBy(() -> service.publishProviderRoute(routeCommand(
                MetadataScope.GLOBAL, MetadataScope.APP, true, null
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("GLOBAL");

        verifyNoInteractions(provider);
    }

    @Test
    void rejectsDisabledTemplate() {
        when(repository.findTemplate(MetadataScope.APP, 201L, "python-worker", 1))
                .thenReturn(Optional.of(templateRow(
                        MetadataScope.APP, 201L, "python-worker", 1, TEMPLATE_DIGEST, false
                )));

        assertThatThrownBy(() -> service.publishProviderRoute(routeCommand(
                MetadataScope.APP, MetadataScope.APP, true, null
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("禁用");

        verifyNoInteractions(provider);
    }

    @Test
    void rejectsProviderThatDoesNotAllowGlobalRoutes() {
        when(provider.allowedRouteScopes()).thenReturn(Set.of(MetadataScope.APP));
        when(repository.findTemplate(MetadataScope.GLOBAL, null, "python-worker", 1))
                .thenReturn(Optional.of(templateRow(
                        MetadataScope.GLOBAL, null, "python-worker", 1, TEMPLATE_DIGEST, true
                )));

        assertThatThrownBy(() -> service.publishProviderRoute(routeCommand(
                MetadataScope.GLOBAL, MetadataScope.GLOBAL, true, null
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("GLOBAL");

        verify(provider, never()).validateRouteConfiguration(any(), any());
    }

    @Test
    void routeCheckReturnsInvalidResultForRejectedCredentialReference() {
        when(repository.findTemplate(MetadataScope.APP, 201L, "python-worker", 1))
                .thenReturn(Optional.of(templateRow(
                        MetadataScope.APP, 201L, "python-worker", 1, TEMPLATE_DIGEST, true
                )));
        doThrow(new SecurityException("sandbox provider credential reference is not allowed for this route"))
                .when(provider).validateRouteConfiguration(any(), eq("{}"));

        var result = service.checkRoute(
                new SandboxRuntimeScope(101L, 201L),
                MetadataScope.APP,
                MetadataScope.APP,
                "python-worker",
                1,
                "fake",
                "v1",
                "{}",
                false
        );

        assertThat(result.valid()).isFalse();
        assertThat(result.healthy()).isNull();
        assertThat(result.safeMessage()).contains("credential reference");
    }

    @Test
    void routeCheckReturnsInvalidResultForUnknownCredentialReference() {
        when(repository.findTemplate(MetadataScope.APP, 201L, "python-worker", 1))
                .thenReturn(Optional.of(templateRow(
                        MetadataScope.APP, 201L, "python-worker", 1, TEMPLATE_DIGEST, true
                )));
        doThrow(new IllegalStateException("sandbox provider credential reference is not configured"))
                .when(provider).validateRouteConfiguration(any(), eq("{}"));

        var result = service.checkRoute(
                new SandboxRuntimeScope(101L, 201L),
                MetadataScope.APP,
                MetadataScope.APP,
                "python-worker",
                1,
                "fake",
                "v1",
                "{}",
                false
        );

        assertThat(result.valid()).isFalse();
        assertThat(result.healthy()).isNull();
        assertThat(result.safeMessage()).contains("not configured");
    }

    @Test
    void disablingExistingRouteDoesNotRequireProviderOrEnabledTemplate() {
        SandboxConfigurationRepository.SandboxProviderRouteRow existing = providerRouteRow(
                MetadataScope.APP, 201L, MetadataScope.APP, 201L, "python-worker", 1,
                TEMPLATE_DIGEST, "missing", "v1", "{}", true, 4L
        );
        when(repository.findProviderRoute(MetadataScope.APP, 201L, "route", 1))
                .thenReturn(Optional.of(existing));
        when(repository.upsertProviderRoute(any(), eq(4L)))
                .thenAnswer(invocation -> providerRouteRow(invocation.getArgument(0), 5L));

        var disabled = service.publishProviderRoute(new PublishProviderRouteCommand(
                201L, MetadataScope.APP, "route", 1, MetadataScope.APP, "python-worker", 1,
                "missing", "v1", "{}", false, 4L, actor(903L)
        ));

        assertThat(disabled.enabled()).isFalse();
        assertThat(disabled.routeDigest()).isEqualTo(existing.routeDigest());
        verify(repository, never()).findTemplate(any(), any(), any(), anyInt());
        verify(providers, never()).require(any(), any());
    }

    @Test
    void rejectsChangedRouteContentWithinExistingVersion() {
        SandboxConfigurationRepository.SandboxProviderRouteRow existing = providerRouteRow(
                MetadataScope.APP, 201L, MetadataScope.APP, 201L, "python-worker", 1,
                TEMPLATE_DIGEST, "fake", "v1", "{}", true, 4L
        );
        when(repository.findProviderRoute(MetadataScope.APP, 201L, "route", 1))
                .thenReturn(Optional.of(existing));

        PublishProviderRouteCommand changed = new PublishProviderRouteCommand(
                201L, MetadataScope.APP, "route", 1, MetadataScope.APP, "python-worker", 1,
                "fake", "v1", "{\"changed\":true}", false, 4L, actor(903L)
        );
        assertThatThrownBy(() -> service.publishProviderRoute(changed))
                .isInstanceOf(SandboxConfigurationContentConflictException.class);
    }

    @Test
    void rejectsNonUserActorBeforePersistence() {
        assertThatThrownBy(() -> service.publishTemplate(new PublishTemplateCommand(
                201L, MetadataScope.GLOBAL, "python-worker", 1, TEMPLATE_SNAPSHOT, true, null,
                new SandboxConfigActor(PrincipalType.SYSTEM, null)
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SYS_USER");
    }

    private PublishProviderRouteCommand routeCommand(
            MetadataScope routeScope,
            MetadataScope templateScope,
            boolean enabled,
            Long expectedVersionNo
    ) {
        return new PublishProviderRouteCommand(
                201L, routeScope, "route", 1, templateScope, "python-worker", 1,
                "fake", "v1", "{}", enabled, expectedVersionNo, actor(903L)
        );
    }

    private SandboxConfigurationRepository.SandboxTemplateDraft capturedTemplateDraft() {
        ArgumentCaptor<SandboxConfigurationRepository.SandboxTemplateDraft> captor =
                ArgumentCaptor.forClass(SandboxConfigurationRepository.SandboxTemplateDraft.class);
        verify(repository).upsertTemplate(captor.capture(), isNull());
        return captor.getValue();
    }

    private SandboxConfigurationRepository.SandboxProfileDraft capturedProfileDraft() {
        ArgumentCaptor<SandboxConfigurationRepository.SandboxProfileDraft> captor =
                ArgumentCaptor.forClass(SandboxConfigurationRepository.SandboxProfileDraft.class);
        verify(repository).upsertProfile(captor.capture(), isNull());
        return captor.getValue();
    }

    private static SandboxConfigActor actor(long id) {
        return new SandboxConfigActor(PrincipalType.SYS_USER, id);
    }

    private static SandboxConfigurationRepository.SandboxTemplateRow templateRow(
            SandboxConfigurationRepository.SandboxTemplateDraft draft,
            long versionNo
    ) {
        return new SandboxConfigurationRepository.SandboxTemplateRow(
                draft.id(), draft.scope(), draft.appId(), draft.code(), draft.version(), draft.digest(),
                draft.templateSnapshot(), draft.enabled(), draft.now(), draft.now(), draft.now(), versionNo,
                draft.actorType(), draft.actorId(), draft.actorType(), draft.actorId()
        );
    }

    private static SandboxConfigurationRepository.SandboxTemplateRow templateRow(
            MetadataScope scope,
            Long appId,
            String code,
            int version,
            String digest,
            boolean enabled
    ) {
        return new SandboxConfigurationRepository.SandboxTemplateRow(
                7101L, scope, appId, code, version, digest, TEMPLATE_SNAPSHOT, enabled,
                NOW, NOW, NOW, 0L, PrincipalType.SYS_USER, 901L, PrincipalType.SYS_USER, 901L
        );
    }

    private static SandboxConfigurationRepository.SandboxProfileRow profileRow(
            SandboxConfigurationRepository.SandboxProfileDraft draft,
            long versionNo
    ) {
        return new SandboxConfigurationRepository.SandboxProfileRow(
                draft.id(), draft.scope(), draft.appId(), draft.code(), draft.version(), draft.digest(),
                draft.ttlSeconds(), draft.networkAllowed(), draft.backgroundProcessAllowed(), draft.enabled(),
                draft.now(), draft.now(), draft.now(), versionNo,
                draft.actorType(), draft.actorId(), draft.actorType(), draft.actorId()
        );
    }

    private static SandboxConfigurationRepository.SandboxProfileRow profileRow(
            MetadataScope scope,
            Long appId,
            String code,
            int version,
            long ttlSeconds,
            boolean networkAllowed,
            boolean backgroundProcessAllowed,
            boolean enabled,
            long versionNo
    ) {
        String digest = digest("sandbox-profile-config", scope.name(), appId == null ? "" : appId.toString(), code,
                Integer.toString(version), Long.toString(ttlSeconds), Boolean.toString(networkAllowed),
                Boolean.toString(backgroundProcessAllowed));
        return new SandboxConfigurationRepository.SandboxProfileRow(
                7201L, scope, appId, code, version, digest, ttlSeconds, networkAllowed,
                backgroundProcessAllowed, enabled, NOW, NOW, NOW, versionNo,
                PrincipalType.SYS_USER, 901L, PrincipalType.SYS_USER, 901L
        );
    }

    private static SandboxConfigurationRepository.SandboxProviderRouteRow providerRouteRow(
            SandboxConfigurationRepository.SandboxProviderRouteDraft draft,
            long versionNo
    ) {
        return new SandboxConfigurationRepository.SandboxProviderRouteRow(
                draft.id(), draft.scope(), draft.appId(), draft.code(), draft.version(),
                draft.templateScope(), draft.templateAppId(), draft.templateCode(), draft.templateVersion(),
                draft.templateDigest(), draft.providerCode(), draft.protocolVersion(), draft.routeDigest(),
                draft.routeSnapshot(), draft.enabled(), draft.now(), draft.now(), draft.now(), versionNo,
                draft.actorType(), draft.actorId(), draft.actorType(), draft.actorId()
        );
    }

    private static SandboxConfigurationRepository.SandboxProviderRouteRow providerRouteRow(
            MetadataScope scope,
            Long appId,
            MetadataScope templateScope,
            Long templateAppId,
            String templateCode,
            int templateVersion,
            String templateDigest,
            String providerCode,
            String protocolVersion,
            String routeSnapshot,
            boolean enabled,
            long versionNo
    ) {
        return new SandboxConfigurationRepository.SandboxProviderRouteRow(
                7301L, scope, appId, "route", 1, templateScope, templateAppId, templateCode,
                templateVersion, templateDigest, providerCode, protocolVersion, "sha256:" + "b".repeat(64),
                routeSnapshot, enabled, NOW, NOW, NOW, versionNo,
                PrincipalType.SYS_USER, 901L, PrincipalType.SYS_USER, 901L
        );
    }

    private static String digest(String... parts) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            for (String part : parts) {
                byte[] bytes = part.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                digest.update(Integer.toString(bytes.length).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                digest.update((byte) ':');
                digest.update(bytes);
                digest.update((byte) '\n');
            }
            return "sha256:" + java.util.HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }    private static org.springframework.transaction.support.TransactionOperations transactions() {
        return new org.springframework.transaction.support.TransactionOperations() {
            @Override public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                return action.doInTransaction(new org.springframework.transaction.support.SimpleTransactionStatus());
            }
        };
    }

}
