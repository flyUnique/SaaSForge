package io.saasforge.esign.application;

import io.saasforge.esign.application.command.EsignProviderReadinessCommand;
import io.saasforge.esign.application.command.UpsertEsignSealBindingCommand;
import io.saasforge.esign.application.command.UpsertEsignSubjectBindingCommand;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderBindingStatus;
import io.saasforge.esign.domain.EsignProviderSealBinding;
import io.saasforge.esign.domain.EsignProviderSubjectBinding;
import io.saasforge.esign.domain.EsignProviderSubjectType;
import io.saasforge.esign.domain.EsignSubjectRef;
import io.saasforge.esign.domain.EsignSubjectRefType;
import io.saasforge.esign.port.EsignBindingSubjectResolverPort;
import io.saasforge.esign.port.EsignProviderSealBindingRepository;
import io.saasforge.esign.port.EsignProviderSubjectBindingRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EsignProviderBindingApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    private final EsignProviderSubjectBindingRepository subjectRepository =
            mock(EsignProviderSubjectBindingRepository.class);
    private final EsignProviderSealBindingRepository sealRepository = mock(EsignProviderSealBindingRepository.class);
    private final EsignBindingSubjectResolverPort subjectResolver = mock(EsignBindingSubjectResolverPort.class);
    private final EsignProviderBindingApplicationService service = new EsignProviderBindingApplicationService(
            subjectRepository,
            sealRepository,
            subjectResolver,

           sequence(5000L),
            Clock.fixed(NOW, ZoneOffset.UTC)
    );

    @Test
    void createsAppScopedSubjectAndSealBindingsAndAuditsOnlyMaskedReferences() {
        when(subjectResolver.exists(1L, EsignSubjectRefType.CONTRACT_SIGNER_PROFILE, "1201")).thenReturn(true);
        when(subjectResolver.exists(1L, EsignSubjectRefType.CONTRACT_SEAL_PROFILE, "1301")).thenReturn(true);

        EsignProviderSubjectBinding subject = service.upsertSubjectBinding(context(Set.of()),
                new UpsertEsignSubjectBindingCommand(
                        null, null, EsignProvider.ESIGNBAO, EsignProviderSubjectType.SIGNER_PROFILE,
                        "1201", " account-1201 ", null, EsignProviderBindingStatus.ACTIVE
                ));
        EsignProviderSealBinding seal = service.upsertSealBinding(context(Set.of()),
                new UpsertEsignSealBindingCommand(
                        null, null, EsignProvider.ESIGNBAO, 1301L, " seal-1301 ",
                        EsignProviderBindingStatus.ACTIVE
                ));

        assertThat(subject.appId()).isEqualTo(1L);
        assertThat(subject.providerAccountId()).isEqualTo("account-1201");
        assertThat(seal.appId()).isEqualTo(1L);
        assertThat(seal.providerSealId()).isEqualTo("seal-1301");
        verify(subjectRepository).insert(subject);
        verify(sealRepository).insert(seal);
    }

    @Test
    void rejectsSubjectThatDoesNotExistInCurrentApp() {
        when(subjectResolver.exists(1L, EsignSubjectRefType.CONTRACT_SIGNING_ENTITY, "1101"))
                .thenReturn(false);

        assertThatThrownBy(() -> service.upsertSubjectBinding(context(Set.of()),
                new UpsertEsignSubjectBindingCommand(
                        null, null, EsignProvider.ESIGNBAO, EsignProviderSubjectType.SIGNING_ENTITY,
                        "1101", null, "org-1101", EsignProviderBindingStatus.ACTIVE
                )))
                .isInstanceOf(EsignException.class)
                .hasMessageContaining("binding subject does not exist in current App");
    }

    @Test
    void rejectsCrossAppAndStaleUpdates() {
        when(subjectRepository.findById(1L, 99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.upsertSubjectBinding(context(Set.of()),
                new UpsertEsignSubjectBindingCommand(
                        99L, 0L, EsignProvider.ESIGNBAO, EsignProviderSubjectType.SIGNER_PROFILE,
                        "1201", "account-1201", null, EsignProviderBindingStatus.ACTIVE
                )))
                .isInstanceOf(EsignException.class)
                .hasMessageContaining("provider binding not found");

        EsignProviderSubjectBinding current = subjectBinding(99L, 0L);
        when(subjectRepository.findById(1L, 99L)).thenReturn(Optional.of(current));
        assertThatThrownBy(() -> service.upsertSubjectBinding(context(Set.of()),
                new UpsertEsignSubjectBindingCommand(
                        99L, 3L, EsignProvider.ESIGNBAO, EsignProviderSubjectType.SIGNER_PROFILE,
                        "1201", "account-1201", null, EsignProviderBindingStatus.ACTIVE
                )))
                .isInstanceOf(EsignException.class)
                .hasMessageContaining("version conflict");
    }

    @Test
    void maskedProviderIdsArePreservedWhenManagementUpdatesOmitThem() {
        EsignProviderSubjectBinding currentSubject = subjectBinding(99L, 0L);
        EsignProviderSealBinding currentSeal = sealBinding();
        when(subjectRepository.findById(1L, 99L)).thenReturn(Optional.of(currentSubject));
        when(sealRepository.findById(1L, 100L)).thenReturn(Optional.of(currentSeal));
        when(subjectResolver.exists(1L, EsignSubjectRefType.CONTRACT_SIGNER_PROFILE, "1201")).thenReturn(true);
        when(subjectResolver.exists(1L, EsignSubjectRefType.CONTRACT_SEAL_PROFILE, "1301")).thenReturn(true);
        when(subjectRepository.update(any(), eq(0L))).thenReturn(true);
        when(sealRepository.update(any(), eq(0L))).thenReturn(true);

        EsignProviderSubjectBinding updatedSubject = service.upsertSubjectBinding(context(Set.of()),
                new UpsertEsignSubjectBindingCommand(
                        99L, 0L, EsignProvider.ESIGNBAO, EsignProviderSubjectType.SIGNER_PROFILE,
                        "1201", null, null, EsignProviderBindingStatus.DISABLED
                ));
        EsignProviderSealBinding updatedSeal = service.upsertSealBinding(context(Set.of()),
                new UpsertEsignSealBindingCommand(
                        100L, 0L, EsignProvider.ESIGNBAO, 1301L, null,
                        EsignProviderBindingStatus.DISABLED
                ));

        assertThat(updatedSubject.providerAccountId()).isEqualTo("account-1201");
        assertThat(updatedSubject.status()).isEqualTo(EsignProviderBindingStatus.DISABLED);
        assertThat(updatedSeal.providerSealId()).isEqualTo("seal-1301");
        assertThat(updatedSeal.status()).isEqualTo(EsignProviderBindingStatus.DISABLED);
    }

    @Test
    void readinessReportsEachMissingBindingAndCatalogMasksProviderIdsWithoutManagePermission() {
        when(subjectRepository.findAll(1L, EsignProvider.ESIGNBAO)).thenReturn(List.of(subjectBinding(99L, 0L)));
        when(sealRepository.findAll(1L, EsignProvider.ESIGNBAO)).thenReturn(List.of(sealBinding()));
        EsignProviderReadiness readiness = service.checkReadiness(context(Set.of()),
                new EsignProviderReadinessCommand(
                        EsignProvider.ESIGNBAO,
                        new EsignSubjectRef(EsignSubjectRefType.CONTRACT_SIGNER_PROFILE, "1201"),
                        new EsignSubjectRef(EsignSubjectRefType.CONTRACT_SIGNING_ENTITY, "1101"),
                        new EsignSubjectRef(EsignSubjectRefType.CONTRACT_SEAL_PROFILE, "1301")
                ));
        EsignProviderBindingCatalog masked = service.listBindings(context(Set.of()), EsignProvider.ESIGNBAO);
        EsignProviderBindingCatalog visible = service.listBindings(
                context(Set.of("esign:provider-binding:manage")), EsignProvider.ESIGNBAO);

        assertThat(readiness.ready()).isFalse();
        assertThat(readiness.errors()).extracting(EsignProviderReadiness.Error::slot)
                .containsExactly("account", "organization", "seal");
        assertThat(masked.subjectBindings()).singleElement()
                .satisfies(binding -> assertThat(binding.providerAccountId()).isEqualTo("ac****01"));
        assertThat(masked.sealBindings()).singleElement()
                .satisfies(binding -> assertThat(binding.providerSealId()).isEqualTo("se****01"));
        assertThat(visible.subjectBindings()).singleElement()
                .satisfies(binding -> assertThat(binding.providerAccountId()).isEqualTo("account-1201"));
    }

    private static EsignProviderSubjectBinding subjectBinding(Long id, long versionNo) {
        return new EsignProviderSubjectBinding(
                id, 1L, EsignProvider.ESIGNBAO, EsignProviderSubjectType.SIGNER_PROFILE, "1201",
                "account-1201", null, EsignProviderBindingStatus.ACTIVE, NOW, NOW, versionNo
        );
    }

    private static EsignProviderSealBinding sealBinding() {
        return new EsignProviderSealBinding(
                100L, 1L, EsignProvider.ESIGNBAO, 1301L, "seal-1301",
                EsignProviderBindingStatus.ACTIVE, NOW, NOW, 0L
        );
    }

    private static java.util.function.Supplier<Long> sequence(long initial) {
        java.util.concurrent.atomic.AtomicLong value = new java.util.concurrent.atomic.AtomicLong(initial);
        return value::incrementAndGet;
    }

    private static SecurityContext context(Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(101L, "tenant-101", "ADMIN", "Tenant 101", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                Set.of(), permissions, List.of(), "trace-esign-binding"
        );
    }
}
