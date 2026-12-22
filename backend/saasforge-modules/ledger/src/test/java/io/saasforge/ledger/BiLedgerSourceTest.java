package io.saasforge.ledger;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.dataset.PublishedBiDatasetContract;
import io.saasforge.bi.application.dataset.PublishedBiDatasetReadResult;
import io.saasforge.bi.application.dataset.PublishedBiReadService;
import io.saasforge.bi.application.port.BiDatasetExecutionStamp;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.ledger.adapter.bi.BiLedgerSource;
import io.saasforge.ledger.core.LedgerDefinition;
import io.saasforge.reporting.domain.formula.ReportScalar;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BiLedgerSourceTest {
    @Test void preservesDecimalsAndChecksCurrentQueryAuthorizationStampOnSnapshotRead() {
        var reads = mock(PublishedBiReadService.class);
        var repository = mock(BiDatasetRepository.class);
        var queries = mock(BiDatasetQueryPort.class);
        var version = mock(BiDatasetVersion.class);
        when(version.versionId()).thenReturn(4L);
        when(version.exchangeQueryVersionId()).thenReturn(5L);
        when(version.outputSchemaSnapshot()).thenReturn("""
                [{"name":"id","type":"string"},{"name":"amount","type":"decimal"},{"name":"currency","type":"string"},{"name":"party","type":"string"}]
                """);
        when(repository.findPinnedAggregate(1L, 4L)).thenReturn(Optional.of(version));
        var def = LedgerServiceTest.definition();
        var definition = new LedgerDefinition(def.appCode(), def.code(), def.version(), def.label(), "bi", 4L,
                def.columns(), def.rowKeyField(), def.dimensions(), def.metrics(), Map.of(), null);
        var contract = new PublishedBiDatasetContract(7L, "dataset", "Dataset", 4L, 1, "a".repeat(64), 100,
                List.of(), List.of(new PublishedBiDatasetContract.OutputField("id", "string")));
        when(reads.verifyDatasetVersionForReporting(any(), eq(4L))).thenReturn(contract);
        var stamp = new BiDatasetExecutionStamp("a".repeat(64));
        when(queries.resolveExecutionStamp(any(), eq(5L))).thenReturn(stamp);
        var row = new BiDatasetRow(Map.of("id", new BiScalar(BiScalarType.STRING, "9007199254740993"),
                "amount", new BiScalar(BiScalarType.DECIMAL, new BigDecimal("9007199254740993.25")),
                "currency", new BiScalar(BiScalarType.STRING, "HKD"), "party", new BiScalar(BiScalarType.NULL, null)));
        when(reads.loadPinnedDataset(any(), eq(4L), any(), anyBoolean(), anyInt())).thenReturn(new PublishedBiDatasetReadResult(
                version, new BiDatasetQueryResult(List.of("id", "amount", "currency", "party"), List.of(row), LedgerServiceTest.NOW),
                false, LedgerServiceTest.NOW, stamp));
        var source = new BiLedgerSource(reads, repository, queries, new io.saasforge.reporting.adapter.bi.BiReportReadAdapter(reads, new tools.jackson.databind.json.JsonMapper()));
        var result = source.load(LedgerServiceTest.context(1, 2, 3), definition, Map.of(), 100);
        assertThat(result.rows().getFirst().values().get("amount")).isEqualTo(ReportScalar.number("9007199254740993.25"));
        source.authorizeSnapshot(LedgerServiceTest.context(1, 2, 3), definition, Map.of(), result.sourceStamp());
        when(queries.resolveExecutionStamp(any(), eq(5L))).thenReturn(new BiDatasetExecutionStamp("b".repeat(64)));
        assertThatThrownBy(() -> source.authorizeSnapshot(LedgerServiceTest.context(1, 2, 3), definition, Map.of(), result.sourceStamp()))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, error -> assertThat(error.errorCode()).isEqualTo("LEDGER_SOURCE_CHANGED"));
        when(queries.resolveExecutionStamp(any(), eq(5L))).thenThrow(new IllegalStateException("permission revoked"));
        assertThatThrownBy(() -> source.authorize(LedgerServiceTest.context(1, 2, 3), definition, Map.of())).hasMessageContaining("permission revoked");
    }
}
