package io.saasforge.bi.application.release;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.dataset.BiDatasetSchemaContract;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.semantic.BiSemanticValidator;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.semantic.TimeGranularity;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.SimpleTransactionStatus;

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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BiDimensionInstallationServiceTest {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    @Test
    void preparesCompleteTimeSemanticsWithoutChangingAuthoringDraftOrRuntimeHeadAndRejectsOtherApp() {
        Instant now = Instant.parse("2026-10-03T10:00:00Z");
        var datasets = mock(BiDatasetRepository.class);
        var semantics = mock(BiSemanticRepository.class);
        var provider = new NativeInstallationReference(101L, 2, "a".repeat(64));
        var installation = new NativeInstallationReference(101L, 2, "b".repeat(64));
        var dataset = BiDataset.create(31L, 2L, "DATA", "数据", null, 7L, now);
        var query = new BiPublishedQuery(21L, "data", 22L, 1, "c".repeat(64), 23L, 24L, "d".repeat(64),
                "{\"type\":\"object\",\"properties\":{}}", "[{\"name\":\"day\",\"type\":\"date\"}]", 100, 10,
                "bi:dataset", BiDataScopeEnforcement.SQL_GUARD, "e".repeat(64));
        var datasetDraft = BiDatasetVersion.draft(32L, 2L, 31L, 1, query, List.of(), 100, 10, 60, 7L, now);
        var selected = datasetDraft.seal(new io.saasforge.bi.application.dataset.BiDatasetValidator(
                new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper()), Clock.fixed(now, ZoneOffset.UTC))
                .validate(datasetDraft, query), 7L, now);
        when(datasets.findInstalledAggregate(2L, 101L, 32L)).thenReturn(Optional.of(selected));
        when(datasets.findPreparedVersion(2L, 31L, provider)).thenReturn(Optional.of(selected));
        when(datasets.find(2L, 31L)).thenReturn(Optional.of(dataset));
        when(datasets.lock(2L, 31L)).thenReturn(Optional.of(dataset));
        when(datasets.findInstalledDatasetContent(2L, 101L, 32L)).thenReturn(Optional.of(new BiPortableContent.Dataset(
                new BiPortableContent.Parent("DATA", "源数据", null, true), 2,
                new BiPortableContent.Reference("EXCHANGE_QUERY_VERSION", "data", 1), query.parameterSchemaSnapshot(),
                query.outputSchemaSnapshot(), List.of(), query.dataScopeResourceCode(), query.dataScopeEnforcement(),
                query.securityScopeContractDigest(), 100, 10, 60)));
        var parent = BiDimension.create(41L, 2L, 31L, "DAY", "作者资源名", "作者说明", 7L, now);
        when(semantics.findDimensionByCode(2L, 31L, "DAY")).thenReturn(Optional.of(parent));
        when(semantics.lockDimension(2L, 41L)).thenReturn(Optional.of(parent));
        when(semantics.nextDimensionRevisionNo(2L, 41L)).thenReturn(3);
        var content = new BiPortableContent.Dimension(new BiPortableContent.Parent("DAY", "目标日期", "完整时间语义", true), 4,
                new BiPortableContent.Reference("BI_DATASET_VERSION", "DATA", 2), "day", DimensionValueType.DATE,
                DimensionSemanticType.TIME, List.of(TimeGranularity.MONTH), null, TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.BETWEEN), "未填写", "yyyy-MM", "DESC");
        var ids = new AtomicLong(1000);
        var transactions = new TransactionOperations() {
            public <T> T execute(TransactionCallback<T> callback) { return callback.doInTransaction(new SimpleTransactionStatus()); }
        };
        var service = new BiDimensionInstallationService(datasets, semantics, mock(io.saasforge.bi.application.port.BiNativePublicationRepository.class),
                new BiSemanticValidator(new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper()), Clock.fixed(now, ZoneOffset.UTC)),
                transactions, Clock.fixed(now, ZoneOffset.UTC), ids::incrementAndGet);
        var prepared = service.prepareInstallation(context(2L), installation, content, provider, 32L, TEST_EXECUTION_FENCE);
        assertThat(prepared.status()).isEqualTo(BiVersionStatus.SEALED);
        assertThat(prepared.analysisTimeZone()).isNull();
        assertThat(prepared.timeGranularities()).containsExactly(TimeGranularity.MONTH);
        assertThat(prepared.displayFormat()).isEqualTo("yyyy-MM");
        assertThat(prepared.defaultSort()).isEqualTo("DESC");
        assertThat(parent.currentPublishedVersionId()).isNull();
        assertThat(parent.name()).isEqualTo("作者资源名");
        verify(semantics).insertSealedDimension(prepared, content, installation, 7L, now);
        verify(semantics, never()).insertDimensionDraft(any());
        assertThatThrownBy(() -> service.prepareInstallation(context(3L), installation, content, provider, 32L, TEST_EXECUTION_FENCE))
                .hasMessageContaining("BI_INSTALLATION_DATASET_UNAVAILABLE");
    }

    private static SecurityContext context(Long appId) {
        return new SecurityContext(new TenantContext(1L, "tenant", "INTERNAL", "Tenant", 1L),
                new AppContext(appId, "app-" + appId, "App", 1L), new SecurityActor(PrincipalType.SYS_USER, 7L, "Operator", "INTERNAL"),
                Set.of(), Set.of("bi:semantic:read", "bi:semantic:write", "bi:semantic:publish"), List.of(), "dimension-installation");
    }
}
