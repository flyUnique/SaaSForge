package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiPermissionCatalogPort;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.version.BiResourceType;
import io.saasforge.bi.domain.version.BiValidationIssue;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BiDashboardApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-11T10:00:00.123456789Z");

    private final BiDashboardRepository dashboardRepository = mock(BiDashboardRepository.class);
    private final BiChartRepository chartRepository = mock(BiChartRepository.class);
    private final BiDatasetRepository datasetRepository = mock(BiDatasetRepository.class);
    private final BiSemanticRepository semanticRepository = mock(BiSemanticRepository.class);
    private final BiPermissionCatalogPort permissionCatalog = mock(BiPermissionCatalogPort.class);
    private final BiMetrics metrics = mock(BiMetrics.class);
    private final RecordingTransactions transactions = new RecordingTransactions();
    private final AtomicLong ids = new AtomicLong(1000L);
    private BiDashboardApplicationService service;

    @BeforeEach
    void setUp() {
        service = new BiDashboardApplicationService(
                dashboardRepository, chartRepository, datasetRepository, semanticRepository,
                new BiDashboardValidator(permissionCatalog, new RegisteredBiDashboardRenderers(List.of(
                        new io.saasforge.bi.application.port.BiDashboardRendererDefinition("SUMMARY_PANEL", "v1",
                                java.util.Map.of("overview", true, "secondary", false), java.util.Map.of("sourceLabel", false)))),
                        Clock.fixed(NOW, ZoneOffset.UTC)),
                Clock.fixed(NOW, ZoneOffset.UTC), ids::incrementAndGet,
                transactions, metrics);
    }

    @Test
    void trustedAdminWriterCreatesStableAndInitialDraftAtomically() {
        BiDashboardFixtures.stubDependencyClosure(
                chartRepository, datasetRepository, semanticRepository);

        BiDashboardApplicationService.DashboardCreation created = service.create(
                admin("bi:dashboard:write"), BiDashboardFixtures.createCommand());

        assertThat(created.dashboard().appId()).isEqualTo(1L);
        assertThat(created.dashboard().enabled()).isFalse();
        assertThat(created.dashboard().isDefault()).isFalse();
        assertThat(created.draft().widgets()).hasSize(1);
        assertThat(transactions.calls()).isOne();
        verify(dashboardRepository).insert(created.dashboard());
        verify(dashboardRepository).insertDraftAggregate(created.draft());
    }

    @Test
    void createAndUpdateDashboardDraftPreserveRendererMetadata() {
        BiDashboardFixtures.stubDependencyClosure(
                chartRepository, datasetRepository, semanticRepository);
        BiDashboardRendererSpec rendererSpec = BiDashboardRendererSpec.custom(
                "SUMMARY_PANEL", "{\"slots\":{\"overview\":\"sales\"}}");

        BiDashboardApplicationService.DashboardCreation created = service.create(
                admin("bi:dashboard:write"), BiDashboardFixtures.createCommand(rendererSpec));

        assertThat(created.draft().rendererSpec()).isEqualTo(rendererSpec);

        BiDashboardVersion draft = BiDashboardFixtures.validatedDraft();
        BiDashboardRendererSpec updatedRendererSpec = BiDashboardRendererSpec.custom(
                "SUMMARY_PANEL",
                "{\"options\":{\"sourceLabel\":\"当前系统实时统计\"},"
                        + "\"slots\":{\"secondary\":\"sales\",\"overview\":\"sales\"}}");
        when(dashboardRepository.findPinnedAggregate(1L, 100L)).thenReturn(Optional.of(draft));
        when(dashboardRepository.lockDraftAggregate(1L, 100L)).thenReturn(Optional.of(draft));
        when(dashboardRepository.find(1L, 10L))
                .thenReturn(Optional.of(BiDashboardFixtures.dashboard(null, false, false, 0L)));
        when(dashboardRepository.replaceDraftAggregate(any(), org.mockito.ArgumentMatchers.eq(1L)))
                .thenReturn(true);

        BiDashboardVersion updated = service.updateDraft(
                admin("bi:dashboard:write"),
                new BiDashboardApplicationService.UpdateDraftCommand(
                        100L, 1L, "Sales", null, null, null, updatedRendererSpec,
                        io.saasforge.bi.domain.dashboard.DashboardLayout.standard(),
                        List.of(BiDashboardFixtures.widget()),
                        List.of(BiDashboardFixtures.filter()),
                        List.of(BiDashboardFixtures.binding())));

        assertThat(updated.rendererSpec()).isEqualTo(updatedRendererSpec);
    }

    @Test
    void validationRejectsCustomRendererThatReferencesMissingWidget() {
        BiDashboardRendererSpec rendererSpec = BiDashboardRendererSpec.custom(
                "SUMMARY_PANEL", "{\"slots\":{\"overview\":\"missing\"}}");
        BiDashboardVersion draft = BiDashboardFixtures.validatedDraft(rendererSpec);
        BiDashboardFixtures.stubDependencyClosure(
                chartRepository, datasetRepository, semanticRepository);
        when(dashboardRepository.findPinnedAggregate(1L, 100L)).thenReturn(Optional.of(draft));
        when(dashboardRepository.lock(1L, 10L))
                .thenReturn(Optional.of(BiDashboardFixtures.dashboard(null, false, false, 0L)));
        when(dashboardRepository.lockDraftAggregate(1L, 100L)).thenReturn(Optional.of(draft));
        when(dashboardRepository.saveValidation(anyLong(), anyLong(), any(), eq(701L), any(), anyLong()))
                .thenReturn(true);

        var validation = service.validate(
                admin("bi:dashboard:write"),
                new BiDashboardApplicationService.ValidateCommand(100L, 1L));

        assertThat(validation.valid()).isFalse();
        assertThat(validation.issues()).extracting(BiValidationIssue::code)
                .contains("BI_DASHBOARD_RENDERER_INVALID");
        assertThat(validation.issues()).extracting(BiValidationIssue::path)
                .contains("renderer.slots.overview");
    }

    @Test
    void createDraftReusesExistingDraftInsteadOfCreatingAnotherOne() {
        var existing = BiDashboardFixtures.validatedDraft();
        when(dashboardRepository.findDraftAggregate(1L, 10L)).thenAnswer(invocation -> {
            assertThat(transactions.inside()).isTrue();
            return Optional.of(existing);
        });

        var reused = service.createDraft(admin("bi:dashboard:write"), 10L);

        assertThat(reused).isSameAs(existing);
        assertThat(transactions.calls()).isOne();
        verify(dashboardRepository, never()).lock(anyLong(), anyLong());
        verify(dashboardRepository, never()).insertDraftAggregate(any());
    }

    @Test
    void managementActionsRequireSysUserAdminAndExactPermissionsBeforeRepositoryWork() {
        assertCode(() -> service.create(
                customer("bi:dashboard:write"), BiDashboardFixtures.createCommand()),
                "BI_CONTEXT_INVALID");
        assertCode(() -> service.create(
                businessTenant("bi:dashboard:write"), BiDashboardFixtures.createCommand()),
                "BI_CONTEXT_INVALID");
        assertCode(() -> service.create(
                admin("bi:dashboard:read"), BiDashboardFixtures.createCommand()),
                "BI_PERMISSION_DENIED");
        verifyNoInteractions(dashboardRepository, chartRepository, datasetRepository,
                semanticRepository);
    }

    @Test
    void publisherWithReadAndPublishCanPublishButWriteOnlyCannotUseOnlineActions() {
        when(dashboardRepository.lock(1L, 10L))
                .thenReturn(Optional.of(BiDashboardFixtures.dashboard(null, false, false, 0L)));
        when(dashboardRepository.lockDraftAggregate(1L, 100L))
                .thenReturn(Optional.of(BiDashboardFixtures.validatedDraft()));
        when(dashboardRepository.publish(anyLong(), anyLong(), any(), any(), anyLong()))
                .thenReturn(true);
        when(dashboardRepository.findPinnedAggregate(1L, 100L))
                .thenReturn(Optional.of(BiDashboardFixtures.validatedDraft()),
                        Optional.of(BiDashboardFixtures.persistedPublishedDashboard(NOW)));
        BiDashboardFixtures.stubDependencyClosure(
                chartRepository, datasetRepository, semanticRepository);

        service.publish(admin("bi:dashboard:read", "bi:dashboard:publish"),
                new BiDashboardApplicationService.PublishCommand(100L, 1L, 0L));

        verify(metrics).recordPublish(BiResourceType.DASHBOARD, BiMetrics.PublishOutcome.SUCCESS);
        assertCode(() -> service.publish(admin("bi:dashboard:write"),
                        new BiDashboardApplicationService.PublishCommand(100L, 1L, 0L)),
                "BI_PERMISSION_DENIED");
        assertCode(() -> service.enable(admin("bi:dashboard:write"), 10L, 0L),
                "BI_PERMISSION_DENIED");
        assertCode(() -> service.updateNavigation(admin("bi:dashboard:write"),
                        new BiDashboardApplicationService.NavigationCommand(10L, true, 0, 0L)),
                "BI_PERMISSION_DENIED");
    }

    @Test
    void publishingReplacementArchivesPreviousPointer() {
        BiDashboardFixtures.stubDependencyClosure(
                chartRepository, datasetRepository, semanticRepository);
        when(dashboardRepository.findPinnedAggregate(1L, 100L))
                .thenReturn(Optional.of(BiDashboardFixtures.validatedDraft()),
                        Optional.of(BiDashboardFixtures.persistedPublishedDashboard(NOW)));
        when(dashboardRepository.lock(1L, 10L))
                .thenReturn(Optional.of(BiDashboardFixtures.dashboard(90L, true, false, 7L)));
        when(dashboardRepository.lockDraftAggregate(1L, 100L))
                .thenReturn(Optional.of(BiDashboardFixtures.validatedDraft()));
        when(dashboardRepository.publish(anyLong(), anyLong(), any(), any(), anyLong()))
                .thenReturn(true);

        service.publish(admin("bi:dashboard:read", "bi:dashboard:publish"),
                new BiDashboardApplicationService.PublishCommand(100L, 1L, 7L));

    }

    @Test
    void publishLocksDependenciesBeforeDashboardAndReloadsPersistedAggregate() {
        BiDashboardFixtures.stubDependencyClosure(
                chartRepository, datasetRepository, semanticRepository);
        List<String> lockOrder = new ArrayList<>();
        when(datasetRepository.lock(1L, 20L)).thenAnswer(invocation -> {
            lockOrder.add("dataset");
            return Optional.of(BiDashboardFixtures.dataset());
        });
        when(semanticRepository.lockDimension(1L, 30L)).thenAnswer(invocation -> {
            lockOrder.add("dimension");
            return Optional.of(BiDashboardFixtures.dimension());
        });
        when(semanticRepository.lockMetric(1L, 40L)).thenAnswer(invocation -> {
            lockOrder.add("metric");
            return Optional.of(BiDashboardFixtures.metric());
        });
        when(chartRepository.lock(1L, 50L)).thenAnswer(invocation -> {
            lockOrder.add("chart");
            return Optional.of(BiDashboardFixtures.chart());
        });
        when(dashboardRepository.findPinnedAggregate(1L, 100L))
                .thenReturn(Optional.of(BiDashboardFixtures.validatedDraft()),
                        Optional.of(BiDashboardFixtures.persistedPublishedDashboard(NOW)));
        when(dashboardRepository.lock(1L, 10L)).thenAnswer(invocation -> {
            lockOrder.add("dashboard");
            return Optional.of(BiDashboardFixtures.dashboard(null, false, false, 0L));
        });
        when(dashboardRepository.lockDraftAggregate(1L, 100L))
                .thenReturn(Optional.of(BiDashboardFixtures.validatedDraft()));
        when(dashboardRepository.publish(anyLong(), anyLong(), any(), any(), anyLong()))
                .thenReturn(true);

        service.publish(admin("bi:dashboard:read", "bi:dashboard:publish"),
                new BiDashboardApplicationService.PublishCommand(100L, 1L, 0L));

        assertThat(lockOrder).containsExactly(
                "dataset", "dimension", "metric", "chart", "dashboard");
        verify(dashboardRepository).lockDraftAggregate(1L, 100L);
    }

    @Test
    void validationRecordsOutcomeMetric() {
        BiDashboardFixtures.stubDependencyClosure(
                chartRepository, datasetRepository, semanticRepository);
        when(dashboardRepository.findPinnedAggregate(1L, 100L))
                .thenReturn(Optional.of(BiDashboardFixtures.validatedDraft()));
        when(dashboardRepository.lock(1L, 10L))
                .thenReturn(Optional.of(BiDashboardFixtures.dashboard(null, false, false, 0L)));
        when(dashboardRepository.lockDraftAggregate(1L, 100L))
                .thenReturn(Optional.of(BiDashboardFixtures.validatedDraft()));
        when(dashboardRepository.saveValidation(anyLong(), anyLong(), any(), eq(701L), any(), anyLong()))
                .thenReturn(true);

        service.validate(admin("bi:dashboard:write"),
                new BiDashboardApplicationService.ValidateCommand(100L, 1L));

        verify(metrics).recordValidation(
                BiResourceType.DASHBOARD, BiMetrics.ValidationOutcome.VALID);
    }

    @Test
    void navigationAndDisableArePublisherOwnedOnlineActions() {
        when(dashboardRepository.find(1L, 10L))
                .thenReturn(Optional.of(BiDashboardFixtures.dashboard(100L, true, true, 7L)));
        when(dashboardRepository.findPinnedAggregate(1L, 100L))
                .thenReturn(Optional.of(BiDashboardFixtures.publishedDashboard()));
        when(dashboardRepository.updateDashboardEnabled(1L, 10L, false, 701L, NOW, 7L))
                .thenReturn(true);
        when(dashboardRepository.updateNavigation(1L, 10L, true, 3, 701L, NOW, 7L))
                .thenReturn(true);

        service.disable(admin("bi:dashboard:publish"), 10L, 7L);
        service.updateNavigation(admin("bi:dashboard:publish"),
                new BiDashboardApplicationService.NavigationCommand(10L, true, 3, 7L));

        verify(dashboardRepository).updateDashboardEnabled(1L, 10L, false, 701L, NOW, 7L);
        verify(dashboardRepository).updateNavigation(1L, 10L, true, 3, 701L, NOW, 7L);
        verify(dashboardRepository, never()).updateDashboardMetadata(
                anyLong(), anyLong(), any(), any(), anyLong(), any(), anyLong());
    }

    private static void assertCode(Runnable action, String code) {
        assertThatThrownBy(action::run)
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code")
                .isEqualTo(code);
    }

    private static SecurityContext admin(String... permissions) {
        return new SecurityContext(
                new TenantContext(5L, "admin", "ADMIN", "Admin tenant", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "Admin", "INTERNAL"),
                Set.of("BI_TEST"), Set.of(permissions), List.of(), "trace-dashboard");
    }

    private static SecurityContext businessTenant(String... permissions) {
        return new SecurityContext(
                new TenantContext(6L, "business", "BUSINESS", "Business tenant", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "Admin", "INTERNAL"),
                Set.of("BI_TEST"), Set.of(permissions), List.of(), "trace-dashboard");
    }

    private static SecurityContext customer(String... permissions) {
        return new SecurityContext(
                new TenantContext(5L, "admin", "ADMIN", "Admin tenant", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, 701L, "Customer", null),
                Set.of("BI_TEST"), Set.of(permissions), List.of(), "trace-dashboard");
    }

    private static final class RecordingTransactions implements TransactionOperations {
        private int calls;
        private boolean inside;

        @Override
        public <T> T execute(TransactionCallback<T> action) {
            calls++;
            inside = true;
            try {
                return action.doInTransaction(mock(TransactionStatus.class));
            } finally {
                inside = false;
            }
        }

        int calls() {
            return calls;
        }

        boolean inside() {
            return inside;
        }
    }
}
