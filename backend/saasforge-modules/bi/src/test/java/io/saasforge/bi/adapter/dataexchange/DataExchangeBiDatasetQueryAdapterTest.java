package io.saasforge.bi.adapter.dataexchange;

import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiDatasetExecutionStamp;
import io.saasforge.bi.application.port.BiDatasetQueryRequest;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.application.query.PublishedQueryCatalogItem;
import io.saasforge.dataexchange.application.query.PublishedQueryColumn;
import io.saasforge.dataexchange.application.query.PublishedQueryExecutionRequest;
import io.saasforge.dataexchange.application.query.PublishedQueryExecutionStamp;
import io.saasforge.dataexchange.application.query.PublishedQueryResult;
import io.saasforge.dataexchange.application.query.PublishedQueryResultException;
import io.saasforge.dataexchange.application.port.SqlQueryExecutionException;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Constructor;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DataExchangeBiDatasetQueryAdapterTest {

    private static final Instant NOW = Instant.parse("2026-08-11T08:00:00Z");
    private static final String DIGEST_A = "a".repeat(64);
    private static final String DIGEST_B = "b".repeat(64);
    private static final String DIGEST_C = "c".repeat(64);
    private final PublishedExchangeQueryReadService exchange =
            mock(PublishedExchangeQueryReadService.class);
    private DataExchangeBiDatasetQueryAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new DataExchangeBiDatasetQueryAdapter(exchange, org.mockito.Mockito.mock(io.saasforge.dataexchange.application.release.ExchangeInstallationQueryReadService.class), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void exactPublicationLookupUsesAuthorizedQueryReadWithoutCatalogScan() {
        var item = item(1L, "test_bi_query", QueryScopeEnforcementMode.SQL_GUARD);
        when(exchange.getCatalogItem(context(), item.queryVersionId())).thenReturn(item);
        assertThat(adapter.resolvePublishedQuery(context(), item.queryVersionId()).queryVersionDigest()).isEqualTo(DIGEST_A);
        verify(exchange, never()).listCatalog(any());
    }

    @Test
    void catalogMapsExactFieldsExplicitEnforcementAndImmutableOrder() {
        PublishedQueryCatalogItem sqlGuard = item(
                1L, "test_bi_query", QueryScopeEnforcementMode.SQL_GUARD);
        PublishedQueryCatalogItem databasePolicy = item(
                2L, "SECOND", QueryScopeEnforcementMode.DATABASE_POLICY);
        when(exchange.listCatalog(context())).thenReturn(List.of(sqlGuard, databasePolicy));

        List<BiPublishedQuery> result = adapter.listCatalog(context());

        assertThat(result).extracting(BiPublishedQuery::queryCode)
                .containsExactly("test_bi_query", "SECOND");
        assertThat(result).extracting(BiPublishedQuery::dataScopeEnforcement)
                .containsExactly(BiDataScopeEnforcement.SQL_GUARD,
                        BiDataScopeEnforcement.DATABASE_POLICY);
        assertThatThrownBy(() -> result.add(result.getFirst()))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(result.getFirst())
                .extracting(BiPublishedQuery::queryVersionDigest,
                        BiPublishedQuery::dataSourceVersionDigest,
                        BiPublishedQuery::securityScopeContractDigest)
                .containsExactly(DIGEST_A, DIGEST_B, DIGEST_C);
    }

    @Test
    void rowOverflowRetainsExistingBiErrorCodeWithTypedDiagnosticForBoundedConsumers() {
        when(exchange.executeShared(any(), any(), any(String.class)))
                .thenThrow(new SqlQueryExecutionException("EXCHANGE_EXPORT_ROW_LIMIT_EXCEEDED"));
        assertThatThrownBy(() -> adapter.execute(context(),
                new BiDatasetQueryRequest(100L, 11L, Map.of(), 2, 30),
                new BiDatasetExecutionStamp(DIGEST_A)))
                .isInstanceOf(io.saasforge.bi.application.common.BiDatasetRowLimitException.class)
                .extracting("code").isEqualTo("BI_RESULT_TOO_LARGE");
    }

    @Test
    void stampResolutionExposesOnlyDigestAndKeepsNoNativeState() {
        PublishedQueryExecutionStamp nativeStamp = nativeStamp();
        when(exchange.resolveSharedExecutionStamp(context(), 11L)).thenReturn(nativeStamp);

        BiDatasetExecutionStamp first = adapter.resolveExecutionStamp(context(), 11L);
        BiDatasetExecutionStamp second = adapter.resolveExecutionStamp(context(), 11L);

        assertThat(first.digest()).isEqualTo(nativeStamp.digest());
        assertThat(second).isEqualTo(first);
        verify(exchange, times(2)).resolveSharedExecutionStamp(context(), 11L);
        assertThat(DataExchangeBiDatasetQueryAdapter.class.getDeclaredFields())
                .extracting(java.lang.reflect.Field::getType)
                .doesNotContain(PublishedQueryExecutionStamp.class, Map.class);
    }

    @Test
    void boundExecutionUsesReleaseAdmissionAndPreservesValidationMode() {
        PublishedQueryExecutionStamp nativeStamp = nativeStamp();
        when(exchange.resolveReleaseExecutionStamp(
                context(), 701L, 11L, true)).thenReturn(nativeStamp);
        when(exchange.executeRelease(
                eq(context()), eq(701L), any(), eq(nativeStamp.digest()), eq(true)))
                .thenReturn(PublishedQueryResult.bounded(List.of(), List.of()));

        BiDatasetExecutionStamp stamp = adapter.resolveReleaseExecutionStamp(
                context(), 701L, 11L, true);
        adapter.execute(context(), new BiDatasetQueryRequest(
                100L, 11L, 701L, Map.of(), 2, 30, true), stamp);

        verify(exchange).executeRelease(
                eq(context()), eq(701L), any(), eq(nativeStamp.digest()), eq(true));
        verify(exchange, never()).executeShared(any(), any(), any(String.class));
    }

    @Test
    void executionForwardsOnlyOrdinaryExactValuesRowsAndRequestedBounds() {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("text", "HK");
        row.put("flag", true);
        row.put("count", 7L);
        row.put("amount", new BigDecimal("12.50"));
        row.put("day", LocalDate.parse("2026-08-11"));
        row.put("at", OffsetDateTime.parse("2026-08-11T16:00:00+08:00"));
        row.put("empty", null);
        PublishedQueryResult nativeResult = PublishedQueryResult.bounded(List.of(
                new PublishedQueryColumn("text", "string", false),
                new PublishedQueryColumn("flag", "boolean", false),
                new PublishedQueryColumn("count", "integer", false),
                new PublishedQueryColumn("amount", "decimal", false),
                new PublishedQueryColumn("day", "date", false),
                new PublishedQueryColumn("at", "datetime", false),
                new PublishedQueryColumn("empty", "string", false)), List.of(row));
        when(exchange.executeShared(eq(context()), any(), eq(DIGEST_C))).thenReturn(nativeResult);
        LinkedHashMap<String, BiScalar> parameters = new LinkedHashMap<>();
        parameters.put("from", new BiScalar(BiScalarType.DATE, LocalDate.parse("2026-01-01")));
        parameters.put("amount", new BiScalar(BiScalarType.DECIMAL, new BigDecimal("2.30")));
        BiDatasetQueryRequest request = new BiDatasetQueryRequest(
                101L, 11L, parameters, 500, 12);

        BiDatasetQueryResult result = adapter.execute(
                context(), request, new BiDatasetExecutionStamp(DIGEST_C));

        ArgumentCaptor<PublishedQueryExecutionRequest> nativeRequest =
                ArgumentCaptor.forClass(PublishedQueryExecutionRequest.class);
        verify(exchange).executeShared(eq(context()), nativeRequest.capture(), eq(DIGEST_C));
        assertThat(nativeRequest.getValue().queryVersionId()).isEqualTo(11L);
        assertThat(nativeRequest.getValue().parameters()).containsExactlyEntriesOf(Map.of(
                "from", LocalDate.parse("2026-01-01"),
                "amount", new BigDecimal("2.30")));
        assertThat(nativeRequest.getValue().maxRows()).isEqualTo(500);
        assertThat(nativeRequest.getValue().queryTimeoutSeconds()).isEqualTo(12);
        assertThat(result.columns()).containsExactly(
                "text", "flag", "count", "amount", "day", "at", "empty");
        assertThat(result.rows().getFirst().values().values())
                .extracting(BiScalar::type)
                .containsExactly(BiScalarType.STRING, BiScalarType.BOOLEAN,
                        BiScalarType.INTEGER, BiScalarType.DECIMAL, BiScalarType.DATE,
                        BiScalarType.INSTANT, BiScalarType.NULL);
        assertThat(result.rows().getFirst().values().get("at").value())
                .isEqualTo(Instant.parse("2026-08-11T08:00:00Z"));
        assertThat(result.refreshedAt()).isEqualTo(NOW);
    }

    @Test
    void systemParametersCannotEnterAdapterExecution() {
        Map<String, BiScalar> malicious = Map.of(
                "__tenantId", new BiScalar(BiScalarType.INTEGER, 99L));

        assertThatThrownBy(() -> new BiDatasetQueryRequest(
                101L, 11L, malicious, 100, 10))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("system Query parameters");
    }

    @Test
    void unsupportedLossyAndOffsetFreeValuesFailClosed() {
        assertUnsupported(BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE), "integer");
        assertUnsupported(Double.NaN, "decimal");
        assertUnsupported(LocalDateTime.parse("2026-08-11T08:00:00"), "datetime");
        assertUnsupported(LocalTime.NOON, "time");
        assertUnsupported(List.of("x"), "string");
        assertUnsupported(new byte[]{1}, "string");
    }

    @Test
    void rowMismatchUnknownColumnsAndFacadeBusinessFailuresAreNotHidden() {
        PublishedQueryResult mismatch = mock(PublishedQueryResult.class);
        when(mismatch.columns()).thenReturn(List.of(
                new PublishedQueryColumn("known", "string", false)));
        when(mismatch.rows()).thenReturn(List.of(Map.of("unknown", "x")));
        when(exchange.executeShared(eq(context()), any(), eq(DIGEST_C))).thenReturn(mismatch);

        assertThatThrownBy(() -> executeSimple())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("row columns");

        IllegalStateException stale = new IllegalStateException(
                "published query execution stamp is stale");
        when(exchange.executeShared(eq(context()), any(), eq(DIGEST_C))).thenThrow(stale);
        assertThatThrownBy(() -> executeSimple()).isSameAs(stale);
    }

    @Test
    void dataExchangeTimeoutIsMappedToStableBiRuntimeErrorWithoutNativeDetails() {
        when(exchange.executeShared(eq(context()), any(), eq(DIGEST_C)))
                .thenThrow(new SqlQueryExecutionException("EXCHANGE_QUERY_TIMEOUT"));

        assertThatThrownBy(this::executeSimple)
                .isExactlyInstanceOf(BiRuntimeException.class)
                .satisfies(error -> {
                    BiRuntimeException runtime = (BiRuntimeException) error;
                    assertThat(runtime.code()).isEqualTo("BI_QUERY_TIMEOUT");
                    assertThat(runtime.getMessage()).doesNotContain("EXCHANGE_QUERY_TIMEOUT");
                });
    }

    @Test
    void dataExchangeByteLimitIsMappedToStableBiRuntimeErrorWithoutNativeDetails()
            throws Exception {
        when(exchange.executeShared(eq(context()), any(), eq(DIGEST_C)))
                .thenThrow(nativeResultException(
                        "PUBLISHED_QUERY_RESULT_BYTE_LIMIT_EXCEEDED",
                        "native result exceeded byte limit near select * from secrets"));

        assertThatThrownBy(this::executeSimple)
                .isExactlyInstanceOf(BiRuntimeException.class)
                .satisfies(error -> {
                    BiRuntimeException runtime = (BiRuntimeException) error;
                    assertThat(runtime.code()).isEqualTo("BI_RESULT_BYTE_LIMIT");
                    assertThat(runtime.getMessage()).doesNotContain(
                            "select", "secrets", "PUBLISHED_QUERY_RESULT_BYTE_LIMIT_EXCEEDED");
                });
    }

    private void assertUnsupported(Object value, String type) {
        PublishedQueryResult result = mock(PublishedQueryResult.class);
        when(result.columns()).thenReturn(List.of(new PublishedQueryColumn("value", type, false)));
        when(result.rows()).thenReturn(List.of(Map.of("value", value)));
        when(exchange.executeShared(eq(context()), any(), eq(DIGEST_C))).thenReturn(result);

        assertThatThrownBy(() -> executeSimple())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unsupported");
    }

    private BiDatasetQueryResult executeSimple() {
        return adapter.execute(context(), new BiDatasetQueryRequest(
                101L, 11L, Map.of(), 100, 10), new BiDatasetExecutionStamp(DIGEST_C));
    }

    private static PublishedQueryResultException nativeResultException(
            String code,
            String message
    ) throws Exception {
        Constructor<PublishedQueryResultException> constructor =
                PublishedQueryResultException.class.getDeclaredConstructor(
                        String.class, String.class);
        constructor.setAccessible(true);
        return constructor.newInstance(code, message);
    }

    private static PublishedQueryCatalogItem item(
            Long queryId,
            String queryCode,
            QueryScopeEnforcementMode enforcement
    ) {
        return new PublishedQueryCatalogItem(
                queryId, queryCode, queryId + 10, DIGEST_A,
                queryId + 20, queryId + 30, DIGEST_B, "{\"type\":\"object\"}",
                "[]", 1_000, 30, "order:order", enforcement, DIGEST_C);
    }

    private static PublishedQueryExecutionStamp nativeStamp() {
        return PublishedQueryExecutionStamp.create(
                1L, 41L, 1L, 11L, DIGEST_A, 0L,
                ExchangeVersionStatus.PUBLISHED, null, true,
                21L, 31L, DIGEST_B, 0L, ExchangeVersionStatus.PUBLISHED,
                null, true, io.saasforge.metadata.MetadataScope.APP,null,
                io.saasforge.metadata.MetadataScope.APP,null,51L, 0L, DIGEST_C, "d".repeat(64));
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(41L, "tenant-41", "INTERNAL", "Tenant 41", 1L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "Designer", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "11111111111111111111111111111111");
    }
}
