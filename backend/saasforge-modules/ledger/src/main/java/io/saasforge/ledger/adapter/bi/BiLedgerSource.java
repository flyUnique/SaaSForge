package io.saasforge.ledger.adapter.bi;

import io.saasforge.bi.application.dataset.PublishedBiReadService;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.ledger.core.LedgerDefinition;
import io.saasforge.ledger.core.LedgerErrors;
import io.saasforge.ledger.core.LedgerModel.Loaded;
import io.saasforge.ledger.port.LedgerSource;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDatasetLoadRequest;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.security.SecurityContext;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/** Reuses published BI validation, controlled query execution, limit+1 overflow detection and scalar conversion. */
public final class BiLedgerSource implements LedgerSource {
    private final PublishedBiReadService reads;
    private final BiDatasetRepository datasets;
    private final BiDatasetQueryPort queries;
    private final ReportBiReadPort adapter;
    public BiLedgerSource(PublishedBiReadService reads, BiDatasetRepository datasets, BiDatasetQueryPort queries, ReportBiReadPort adapter) {
        this.reads = reads; this.datasets = datasets; this.queries = queries;
        this.adapter = java.util.Objects.requireNonNull(adapter);
    }
    @Override public String key() { return "bi"; }
    @Override public void authorize(SecurityContext context, LedgerDefinition definition, Map<String, ReportScalar> parameters) {
        currentStamp(context, definition);
    }
    @Override public void authorizeSnapshot(SecurityContext context, LedgerDefinition definition,
                                             Map<String, ReportScalar> parameters, String sourceStamp) {
        if (!currentStamp(context, definition).equals(sourceStamp)) throw LedgerErrors.invalid("LEDGER_SOURCE_CHANGED");
    }
    @Override public Loaded load(SecurityContext context, LedgerDefinition definition, Map<String, ReportScalar> parameters, int maximumRows) {
        var contract = reads.verifyDatasetVersionForReporting(context, requiredVersion(definition));
        var parameterTypes = contract.inputParameters().stream().collect(Collectors.toMap(p -> p.parameterKey(), p -> p.valueType()));
        var mapped = new LinkedHashMap<String, BiScalar>();
        parameters.forEach((key, value) -> {
            String type = parameterTypes.get(key);
            if (type == null) throw LedgerErrors.invalid("LEDGER_QUERY_INVALID");
            mapped.put(key, scalar(type, value));
        });
        var loaded = adapter.loadPinnedDataset(context, new ReportDatasetLoadRequest(requiredVersion(definition), mapped, true, maximumRows));
        if (!loaded.table().columns().equals(definition.columns())) throw LedgerErrors.invalid("LEDGER_SOURCE_INVALID");
        return new Loaded(loaded.table().rows(), loaded.executionStamp(), loaded.refreshedAt());
    }
    private String currentStamp(SecurityContext context, LedgerDefinition definition) {
        reads.verifyDatasetVersionForReporting(context, requiredVersion(definition));
        var version = datasets.findPinnedAggregate(context.appId(), requiredVersion(definition)).orElseThrow(LedgerErrors::unavailable);
        // This goes through data-exchange's current permission/data scope and source-policy checks.
        return queries.resolveExecutionStamp(context, version.exchangeQueryVersionId()).digest();
    }
    private static Long requiredVersion(LedgerDefinition definition) {
        if (definition.datasetVersionId() == null) throw LedgerErrors.invalid("LEDGER_DATASET_VERSION_REQUIRED");
        return definition.datasetVersionId();
    }
    private static BiScalar scalar(String type, ReportScalar value) {
        try {
            if (value instanceof ReportScalar.NullValue) return new BiScalar(BiScalarType.NULL, null);
            Object carrier = switch (value) {
                case ReportScalar.TextValue text -> text.value();
                case ReportScalar.NumberValue number -> type.equals("INTEGER") ? number.value().longValueExact() : number.value();
                case ReportScalar.BooleanValue bool -> bool.value();
                case ReportScalar.DateValue date -> date.value();
                case ReportScalar.DateTimeValue datetime -> datetime.value();
                default -> throw LedgerErrors.invalid("LEDGER_QUERY_INVALID");
            };
            return new BiScalar(BiScalarType.valueOf(type), carrier);
        } catch (IllegalArgumentException | ArithmeticException exception) {
            throw LedgerErrors.invalid("LEDGER_QUERY_INVALID");
        }
    }
}
