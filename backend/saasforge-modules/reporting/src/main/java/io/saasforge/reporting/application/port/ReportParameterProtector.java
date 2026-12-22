package io.saasforge.reporting.application.port;

import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.domain.definition.ReportParameterDefinition;
import io.saasforge.reporting.domain.execution.ReportParameterEnvelope;
import io.saasforge.reporting.domain.formula.ReportScalar;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public interface ReportParameterProtector {

    ReportParameterEnvelope protect(List<ReportParameterDefinition> schema,
                                    Map<String, ReportScalar> canonicalParameters);

    Map<String, ReportScalar> restore(ReportParameterEnvelope envelope);

    static ReportParameterProtector identity() {
        return new IdentityProtector();
    }

    final class IdentityProtector implements ReportParameterProtector {

        @Override
        public ReportParameterEnvelope protect(List<ReportParameterDefinition> schema,
                                               Map<String, ReportScalar> canonicalParameters) {
            Objects.requireNonNull(schema, "schema");
            Objects.requireNonNull(canonicalParameters, "canonicalParameters");
            Map<String, ReportParameterDefinition> definitions = new LinkedHashMap<>();
            schema.forEach(definition -> definitions.put(definition.parameterKey(), definition));
            canonicalParameters.forEach((key, value) -> {
                if (!definitions.containsKey(key)) {
                    throw new ReportingRuntimeException(ReportingErrorCode.INVALID_REQUEST,
                            ReportingErrorCode.INVALID_REQUEST.externalCode());
                }
            });
            return new ReportParameterEnvelope(canonicalParameters);
        }

        @Override
        public Map<String, ReportScalar> restore(ReportParameterEnvelope envelope) {
            return Objects.requireNonNull(envelope, "envelope").values();
        }
    }
}
