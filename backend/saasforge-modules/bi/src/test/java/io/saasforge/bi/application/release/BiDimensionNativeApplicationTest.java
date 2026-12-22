package io.saasforge.bi.application.release;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.dataset.BiDatasetSchemaContract;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.semantic.BiSemanticValidator;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.semantic.TimeGranularity;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BiDimensionNativeApplicationTest {
    @AfterEach
    void clearTransaction() { TransactionSynchronizationManager.clear(); }

    @Test
    void pinnedPublicationCreatesAnActualArchivedVersionAndPreservesCompleteAuthoringHead() {
        Instant now = Instant.parse("2026-10-03T11:00:00Z");
        var datasets = mock(BiDatasetRepository.class);
        var semantics = mock(BiSemanticRepository.class);
        var query = new BiPublishedQuery(21L, "data", 22L, 1, "c".repeat(64), 23L, 24L, "d".repeat(64),
                "{\"type\":\"object\",\"properties\":{}}", "[{\"name\":\"day\",\"type\":\"date\"}]", 100, 10,
                "bi:dataset", BiDataScopeEnforcement.SQL_GUARD, "e".repeat(64));
        var dataDraft = BiDatasetVersion.draft(91L, 2L, 31L, 3, query, List.of(), 100, 10, 60, 7L, now);
        var data = dataDraft.withValidation(new BiValidationResult(true, dataDraft.contentDigest(), List.of(), now), 7L, now).publish(7L, now);
        var dataset = BiDataset.create(31L, 2L, "DATA", "数据", null, 7L, now).withPublishedVersion(91L, true, 7L, now);
        var parent = BiDimension.create(41L, 2L, 31L, "DAY", "作者资源名", "作者说明", 7L, now);
        var content = new BiPortableContent.Dimension(new BiPortableContent.Parent("DAY", "目标日期", "完整定义", true), 4,
                new BiPortableContent.Reference("BI_DATASET_VERSION", "DATA", 2), "day", DimensionValueType.DATE,
                DimensionSemanticType.TIME, List.of(TimeGranularity.MONTH), null, TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.BETWEEN), "未填写", "yyyy-MM", "DESC");
        var preparedDraft = BiDimensionVersion.draft(42L, 2L, 41L, 1, 31L, 32L, "day", DimensionValueType.DATE,
                DimensionSemanticType.TIME, List.of(TimeGranularity.MONTH), null, TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.BETWEEN), "未填写", "yyyy-MM", "DESC", 7L, now);
        var prepared = preparedDraft.seal(new BiValidationResult(true, preparedDraft.contentDigest(), List.of(), now), 7L, now);
        var installation = new NativeInstallationReference(101L, 1, "a".repeat(64));
        when(datasets.lock(2L, 31L)).thenReturn(Optional.of(dataset));
        when(datasets.find(2L, 31L)).thenReturn(Optional.of(dataset));
        when(datasets.findPinnedAggregate(2L, 91L)).thenReturn(Optional.of(data));
        when(semantics.findDimension(2L, 41L)).thenReturn(Optional.of(parent));
        when(semantics.lockDimension(2L, 41L)).thenReturn(Optional.of(parent));
        when(semantics.findPreparedDimensionVersion(2L, 41L, installation)).thenReturn(Optional.of(prepared));
        when(semantics.findInstalledDimension(2L, 101L, 42L)).thenReturn(Optional.of(prepared));
        when(semantics.findInstalledDimensionContent(2L, 101L, 42L)).thenReturn(Optional.of(content));
        when(semantics.nextDimensionRevisionNo(2L, 41L)).thenReturn(3);
        when(semantics.insertPinnedDimension(any(), eq(parent.versionNo()))).thenReturn(true);
        var clock = Clock.fixed(now, ZoneOffset.UTC);
        var ids = new AtomicLong(1000);
        var service = new BiDimensionInstallationService(datasets, semantics, mock(io.saasforge.bi.application.port.BiNativePublicationRepository.class),
                new BiSemanticValidator(new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper()), clock), new TransactionTemplate(), clock, ids::incrementAndGet);
        var caller = new SecurityContext(new TenantContext(1L, "tenant", "INTERNAL", "Tenant", 1L),
                new AppContext(2L, "app-2", "App", 1L), new SecurityActor(PrincipalType.SYS_USER, 7L, "Operator", "INTERNAL"),
                Set.of(), Set.of("bi:semantic:read", "bi:semantic:write", "bi:semantic:publish"), List.of(), "native-dimension");
        var before = service.inspectHead(caller, 41L);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        var applied = service.finalizeInstallation(caller, installation, 42L,
                new BiDimensionInstallationService.NativeDatasetSelection(91L, BiDependencySelection.PINNED), before,
                BiPublicationDisposition.PINNED, false, null);
        assertThat(applied.version().status()).isEqualTo(BiVersionStatus.ARCHIVED);
        assertThat(applied.version().datasetVersionId()).isEqualTo(91L);
        assertThat(applied.version().versionId()).isGreaterThan(1000L).isNotEqualTo(42L);
        assertThat(applied.before()).isEqualTo(before);
        assertThat(applied.after()).isEqualTo(before);
        assertThat(applied.after().name()).isEqualTo("作者资源名");
        verify(semantics).insertPinnedDimension(applied.version(), parent.versionNo());
    }
}
