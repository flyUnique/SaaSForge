package io.saasforge.bi.application.release;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.dataset.BiDatasetSchemaContract;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;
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
import java.util.List;
import java.util.Map;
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

class BiMetadataReleaseServiceTest {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);

    private static final Instant NOW = Instant.parse("2026-09-22T05:00:00Z");
    private static final String PARAMETER_SCHEMA = """
            {"type":"object","properties":{"tenantId":{"type":"integer"},"region":{"type":"string"}},"required":["tenantId"]}
            """.trim();
    private static final String OUTPUT_SCHEMA = """
            [{"name":"amount","type":"decimal","sensitive":false},{"name":"memo","type":"string","sensitive":false}]
            """.trim();

    private final BiDatasetRepository datasets = mock(BiDatasetRepository.class);
    private final BiSemanticRepository semantics = mock(BiSemanticRepository.class);
    private final BiDatasetQueryPort queries = mock(BiDatasetQueryPort.class);
    private final AtomicLong ids = new AtomicLong(900L);
    private BiMetadataReleaseService releases;

    @BeforeEach
    void setUp() {
        var schemaContract = new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper());
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        releases = new BiMetadataReleaseService(
                datasets, semantics, queries,
                schemaContract,
                new io.saasforge.bi.application.dataset.BiDatasetValidator(schemaContract, clock),
                new io.saasforge.bi.application.semantic.BiSemanticValidator(schemaContract, clock),
                clock, ids::incrementAndGet,
                new DirectTransactions());
    }

    @Test
    void exportsPublishedDatasetWithAValidLowercaseExchangeQueryCode() {
        BiPublishedQuery query = new BiPublishedQuery(
                301L, "financial_account_analysis_20260923", 901L, 7, digest('1'),
                401L, 402L, digest('2'), PARAMETER_SCHEMA, OUTPUT_SCHEMA,
                1000, 30, "SALES", BiDataScopeEnforcement.SQL_GUARD, digest('a'));
        BiDatasetVersion draft = BiDatasetVersion.draft(
                801L, 1L, 501L, 3, query, List.of(), 100, 10, 180, 701L, NOW.minusSeconds(2));
        BiDatasetVersion published = draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), NOW.minusSeconds(1)), 7L, NOW.minusSeconds(1)).publish(701L, NOW);
        when(datasets.findPinnedAggregate(1L, 801L)).thenReturn(Optional.of(published));
        when(datasets.find(1L, 501L)).thenReturn(Optional.of(dataset(501L, "SALES")));
        when(queries.listCatalog(context())).thenReturn(List.of(query));

        assertThat(releases.exportDataset(context(), 801L).query().resourceCode())
                .isEqualTo("financial_account_analysis_20260923");
    }

    @Test
    void sourceOrdinalDoesNotPreventPublishingChangedMetricUnits() {
        var stableDataset = dataset(501L, "SALES");
        var installedDataset = sealedDataset(801L, 501L);
        var current = publishedMetric(602L, 601L, 501L, 801L);
        var stableMetric = metric(601L, 501L, "TOTAL_AMOUNT", 602L);
        when(datasets.findInstalledAggregate(1L, 701L, 801L)).thenReturn(Optional.of(installedDataset));
        when(datasets.find(1L, 501L)).thenReturn(Optional.of(stableDataset));
        when(semantics.findMetricByCode(1L, 501L, "TOTAL_AMOUNT")).thenReturn(Optional.of(stableMetric));
        when(semantics.lockMetric(1L, 601L)).thenReturn(Optional.of(stableMetric));
        when(semantics.nextMetricRevisionNo(1L, 601L)).thenReturn(9);
        when(semantics.findPinnedMetric(1L, 602L)).thenReturn(Optional.of(current));
        var content = metricContent("USD", DimensionValueType.DECIMAL);
        var sealed = releases.sealMetric(context(), content, 801L,
                new io.saasforge.metadata.installation.NativeInstallationReference(701L, 1, digest('f')), TEST_EXECUTION_FENCE);

        assertThat(sealed.revisionNo()).isEqualTo(9);
        assertThat(sealed.currencyOrUnit()).isEqualTo("USD");
        assertThat(sealed.validation().valid()).isTrue();
    }

    @Test
    void missingRequiredParameterCannotBecomeReadyOrSealed() {
        BiDataset stable = dataset(501L, "SALES");
        when(queries.resolveInstalledQuery(org.mockito.ArgumentMatchers.eq(context()), org.mockito.ArgumentMatchers.any(io.saasforge.metadata.installation.NativeInstallationReference.class), org.mockito.ArgumentMatchers.eq(901L), org.mockito.ArgumentMatchers.any(io.saasforge.metadata.installation.NativeExecutionFence.class))).thenReturn(targetQuery());
        when(datasets.findByCode(1L, "SALES")).thenReturn(Optional.of(stable));
        when(datasets.lock(1L, 501L)).thenReturn(Optional.of(stable));
        when(datasets.nextRevisionNo(1L, 501L)).thenReturn(4);
        var content = datasetContent(List.of(), OUTPUT_SCHEMA, digest('a'));
        var reference = new io.saasforge.metadata.installation.NativeInstallationReference(701L, 1, digest('f'));

        assertThatThrownBy(() -> releases.validateDataset(context(), content, 901L, reference, TEST_EXECUTION_FENCE))
                .hasMessageContaining("BI_DATASET_PARAMETER_MISSING");
        assertThatThrownBy(() -> releases.sealDataset(context(), content, 901L, reference, TEST_EXECUTION_FENCE))
                .hasMessageContaining("BI_DATASET_PARAMETER_MISSING");
        verify(datasets, never()).insertSealed(any(), any(), any(), any(), any());
    }

    @Test
    void invalidMetricEmptyValuePolicyCannotBecomeReadyOrSealed() {
        BiDataset stable = dataset(501L, "SALES");
        when(datasets.findInstalledAggregate(1L, 701L, 801L))
                .thenReturn(Optional.of(sealedDataset(801L, 501L)));
        when(datasets.find(1L, 501L)).thenReturn(Optional.of(stable));
        BiMetric metric = metric(601L, 501L, "TOTAL_AMOUNT", null);
        when(semantics.findMetricByCode(1L, 501L, "TOTAL_AMOUNT"))
                .thenReturn(Optional.of(metric));
        when(semantics.lockMetric(1L, 601L)).thenReturn(Optional.of(metric));
        when(semantics.nextMetricRevisionNo(1L, 601L)).thenReturn(1);
        var valid = metricContent("HKD", DimensionValueType.DECIMAL);
        var invalid = new BiPortableContent.Metric(valid.parent(), valid.sourceRevision(), valid.dataset(),
                valid.sourceColumn(), valid.aggregation(), valid.resultType(), valid.displayFormat(),
                valid.currencyOrUnit(), MetricEmptyValuePolicy.NULL);
        var reference = new io.saasforge.metadata.installation.NativeInstallationReference(701L, 1, digest('f'));

        assertThatThrownBy(() -> releases.validateMetric(context(), invalid, 801L, 701L))
                .hasMessageContaining("BI_METRIC_AGGREGATION_INVALID");
        assertThatThrownBy(() -> releases.sealMetric(context(), invalid, 801L, reference, TEST_EXECUTION_FENCE))
                .hasMessageContaining("BI_METRIC_AGGREGATION_INVALID");
        verify(semantics, never()).insertSealedMetric(any(), any(), any(), any(), any());
    }

    @Test
    void preservesSemanticColumnsAndBindsOnlyTargetQuery() {
        DatasetParameterBinding tenant = DatasetParameterBinding.fixed(
                "tenantId", true, new BiScalar(BiScalarType.INTEGER, 1L));
        DatasetParameterBinding region = DatasetParameterBinding.viewerFilter(
                "region", "region", false, null);
        BiPortableContent.Dataset content = datasetContent(
                List.of(tenant, region), OUTPUT_SCHEMA, digest('a'));
        BiDataset stable = dataset(501L, "SALES");
        when(queries.resolveInstalledQuery(org.mockito.ArgumentMatchers.eq(context()), org.mockito.ArgumentMatchers.any(io.saasforge.metadata.installation.NativeInstallationReference.class), org.mockito.ArgumentMatchers.eq(901L), org.mockito.ArgumentMatchers.any(io.saasforge.metadata.installation.NativeExecutionFence.class))).thenReturn(targetQuery());
        when(datasets.findByCode(1L, "SALES")).thenReturn(Optional.of(stable));
        when(datasets.lock(1L, 501L)).thenReturn(Optional.of(stable));
        when(datasets.nextRevisionNo(1L, 501L)).thenReturn(4,5);

        BiDatasetVersion installed = releases.sealDataset(
                context(), content, 901L, new io.saasforge.metadata.installation.NativeInstallationReference(701L,1,digest('f')), TEST_EXECUTION_FENCE);

        assertThat(installed.exchangeQueryVersionId()).isEqualTo(901L);
        assertThat(installed.parameterBindings()).isEqualTo(content.parameterBindings().stream().map(BiPortableContent.ParameterBinding::toNative).toList());
        assertThat(installed.status()).isEqualTo(BiVersionStatus.SEALED);
        assertThat(installed.outputSchemaSnapshot()).isEqualTo(OUTPUT_SCHEMA);
        assertThat(installed.querySecurityScopeContractDigest()).isEqualTo(digest('a'));
        var reference = new io.saasforge.metadata.installation.NativeInstallationReference(701L,1,digest('f'));
        verify(datasets).insertSealed(installed,content,reference,701L,NOW);
        when(datasets.findInstalledDatasetContent(1L, 701L, installed.versionId())).thenReturn(Optional.of(content));
        when(datasets.findPreparedVersion(1L,501L,reference)).thenReturn(Optional.of(installed));
        assertThat(releases.sealDataset(context(),content,901L,reference, TEST_EXECUTION_FENCE)).isEqualTo(installed);
        verify(datasets,org.mockito.Mockito.times(1)).insertSealed(any(),any(),any(),any(),any());
    }

    @Test
    void reportsTargetSchemaAndSecurityConflictsAtStablePaths() {
        when(queries.resolveInstalledQuery(org.mockito.ArgumentMatchers.eq(context()), org.mockito.ArgumentMatchers.any(io.saasforge.metadata.installation.NativeInstallationReference.class), org.mockito.ArgumentMatchers.eq(901L), org.mockito.ArgumentMatchers.any(io.saasforge.metadata.installation.NativeExecutionFence.class))).thenReturn(targetQuery());

        assertThatThrownBy(() -> releases.sealDataset(context(), datasetContent(List.of(), """
                        [{"name":"amount","type":"string","sensitive":false}]
                        """.trim(), digest('a')), 901L, new io.saasforge.metadata.installation.NativeInstallationReference(701L,1,io.saasforge.common.crypto.Sha256Digests.framed("fixture-native-BiMetadataReleaseServiceTest.java",String.valueOf(datasetContent(List.of(), """
                        [{"name":"amount","type":"string","sensitive":false}]
                        """.trim(), digest('a'))))), TEST_EXECUTION_FENCE))
                .hasMessage("BI_RELEASE_CONFLICT:$.outputSchema");
        assertThatThrownBy(() -> releases.sealDataset(context(), datasetContent(List.of(), OUTPUT_SCHEMA, digest('b')), 901L, new io.saasforge.metadata.installation.NativeInstallationReference(701L,1,io.saasforge.common.crypto.Sha256Digests.framed("fixture-native-BiMetadataReleaseServiceTest.java",String.valueOf(datasetContent(List.of(), OUTPUT_SCHEMA, digest('b'))))), TEST_EXECUTION_FENCE))
                .hasMessage("BI_RELEASE_CONFLICT:$.securityContract");

        verify(datasets, never()).insertSealed(any(), any(), any(), any(), any());
    }

    @Test
    void metricUsesInstalledDatasetAndRejectsInvalidAggregation() {
        BiDataset targetDataset = dataset(501L, "SALES");
        BiDatasetVersion installedDataset = sealedDataset(801L, targetDataset.id());
        BiMetric stableMetric = metric(601L, targetDataset.id(), "TOTAL_AMOUNT", null);
        BiMetric replayMetric = metric(601L, targetDataset.id(), "TOTAL_AMOUNT", 602L);
        when(datasets.findInstalledAggregate(1L, 701L, 801L))
                .thenReturn(Optional.of(installedDataset));
        when(datasets.find(1L, 501L)).thenReturn(Optional.of(targetDataset));
        when(semantics.findMetricByCode(1L, 501L, "TOTAL_AMOUNT"))
                .thenReturn(Optional.of(stableMetric), Optional.of(replayMetric),
                        Optional.of(replayMetric));
        when(semantics.lockMetric(1L, 601L)).thenReturn(Optional.of(stableMetric));
        when(semantics.nextMetricRevisionNo(1L, 601L)).thenReturn(3, 4);
        when(semantics.findPinnedMetric(1L, 602L)).thenReturn(Optional.of(
                publishedMetric(602L, 601L, targetDataset.id(), installedDataset.versionId())));

        BiMetricVersion installed = releases.sealMetric(context(), metricContent("HKD", DimensionValueType.DECIMAL), 801L, new io.saasforge.metadata.installation.NativeInstallationReference(701L,1,io.saasforge.common.crypto.Sha256Digests.framed("fixture-native-BiMetadataReleaseServiceTest.java",String.valueOf(metricContent("HKD", DimensionValueType.DECIMAL)))), TEST_EXECUTION_FENCE);

        assertThat(installed.datasetVersionId()).isEqualTo(801L);
        assertThat(installed.status()).isEqualTo(BiVersionStatus.SEALED);
        assertThat(installed.currencyOrUnit()).isEqualTo("HKD");
        verify(semantics).insertSealedMetric(installed,metricContent("HKD",DimensionValueType.DECIMAL),new io.saasforge.metadata.installation.NativeInstallationReference(701L,1,
                io.saasforge.common.crypto.Sha256Digests.framed("fixture-native-BiMetadataReleaseServiceTest.java",String.valueOf(metricContent("HKD",DimensionValueType.DECIMAL)))),701L,NOW);

        var reference = new io.saasforge.metadata.installation.NativeInstallationReference(701L, 1,
                io.saasforge.common.crypto.Sha256Digests.framed("fixture-native-BiMetadataReleaseServiceTest.java",
                        String.valueOf(metricContent("HKD", DimensionValueType.DECIMAL))));
        when(semantics.findInstalledMetricContent(1L, 701L, installed.versionId())).thenReturn(Optional.of(metricContent("HKD", DimensionValueType.DECIMAL)));
        when(semantics.findPreparedMetricVersion(1L, 601L, reference)).thenReturn(Optional.of(installed));
        assertThat(releases.sealMetric(context(), metricContent("HKD", DimensionValueType.DECIMAL), 801L, reference, TEST_EXECUTION_FENCE))
                .isEqualTo(installed);
        verify(semantics, org.mockito.Mockito.times(1)).insertSealedMetric(any(), any(), any(), any(), any());

        assertThatThrownBy(() -> releases.sealMetric(context(), metricContent("HKD", DimensionValueType.INTEGER), 801L, new io.saasforge.metadata.installation.NativeInstallationReference(701L,1,io.saasforge.common.crypto.Sha256Digests.framed("fixture-native-BiMetadataReleaseServiceTest.java",String.valueOf(metricContent("HKD", DimensionValueType.INTEGER)))), TEST_EXECUTION_FENCE))
                .hasMessage("BI_METRIC_AGGREGATION_INVALID");
    }

    private static BiPortableContent.Dataset datasetContent(
            List<DatasetParameterBinding> bindings,
            String outputSchema,
            String securityDigest
    ) {
        return new BiPortableContent.Dataset(
                new BiPortableContent.Parent("SALES", "Sales", null, true), 3,
                new BiPortableContent.Reference("EXCHANGE_QUERY_VERSION", "SALES_QUERY", 7),
                PARAMETER_SCHEMA, outputSchema, bindings.stream().map(BiPortableContent.ParameterBinding::fromNative).toList(), "SALES",
                BiDataScopeEnforcement.SQL_GUARD, securityDigest, 100, 10, 180);
    }

    private static BiPortableContent.Metric metricContent(
            String unit,
            DimensionValueType resultType
    ) {
        return new BiPortableContent.Metric(
                new BiPortableContent.Parent("TOTAL_AMOUNT", "Total amount", null, true), 2,
                new BiPortableContent.Reference("BI_DATASET_VERSION", "SALES", 3), "amount", MetricAggregation.SUM,
                resultType, "#,##0.00", unit, MetricEmptyValuePolicy.ZERO);
    }

    private static BiPublishedQuery targetQuery() {
        return new BiPublishedQuery(
                301L, "SALES_QUERY", 901L, 19, digest('1'),
                401L, 402L, digest('2'), PARAMETER_SCHEMA, OUTPUT_SCHEMA,
                1000, 30, "SALES", BiDataScopeEnforcement.SQL_GUARD, digest('a'));
    }

    private static BiDataset dataset(Long id, String code) {
        return new BiDataset(
                id, 1L, code, code, null, null, false,
                701L, 701L, NOW, NOW, 0L);
    }

    private static BiMetric metric(
            Long id, Long datasetId, String code, Long currentPublishedVersionId
    ) {
        return new BiMetric(
                id, 1L, datasetId, code, code, null, currentPublishedVersionId,
                currentPublishedVersionId != null,
                701L, 701L, NOW, NOW, 0L);
    }

    private static BiMetricVersion publishedMetric(
            Long versionId, Long metricId, Long datasetId, Long datasetVersionId
    ) {
        BiMetricVersion draft = BiMetricVersion.draft(
                versionId, 1L, metricId, 2, datasetId, datasetVersionId,
                "amount", MetricAggregation.SUM, DimensionValueType.DECIMAL,
                "#,##0.00", "HKD", MetricEmptyValuePolicy.ZERO, 701L, NOW.minusSeconds(2));
        return draft.withValidation(new BiValidationResult(
                        true, draft.contentDigest(), List.of(), NOW.minusSeconds(1)), 7L, NOW.minusSeconds(1)).publish(701L, NOW);
    }

    private static BiDatasetVersion sealedDataset(Long versionId, Long datasetId) {
        BiPublishedQuery query = targetQuery();
        BiDatasetVersion draft = BiDatasetVersion.draft(
                versionId, 1L, datasetId, 3, query, List.of(DatasetParameterBinding.fixed(
                        "tenantId", true, new BiScalar(BiScalarType.INTEGER, 1L))),
                100, 10, 180, 701L, NOW);
        var validator = new io.saasforge.bi.application.dataset.BiDatasetValidator(
                new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper()), Clock.fixed(NOW, ZoneOffset.UTC));
        return draft.seal(validator.validate(draft, query), 701L, NOW);
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(9L, "tenant", "ADMIN", "Tenant", 1L),
                new AppContext(1L, "platform", "Platform Console", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "Admin", "INTERNAL"),
                Set.of("bi:dataset:manage"), Set.of(), List.of(), "trace-bi-release");
    }

    private static String digest(char value) {
        return Character.toString(value).repeat(64);
    }

    private static final class DirectTransactions implements TransactionOperations {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(mock(TransactionStatus.class));
        }
    }
}
