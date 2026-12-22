package io.saasforge.reporting.domain.formula;

import java.util.Objects;

@FunctionalInterface
public interface ReportLookupResolver {
    ReportScalar resolve(String indexNodeKey, ReportScalar key);

    static ReportLookupResolver none() {
        return (indexNodeKey, key) -> ReportScalar.nullValue();
    }

    static ReportLookupResolver exactKey(ReportValueType keyType, ReportLookupResolver delegate) {
        Objects.requireNonNull(keyType, "keyType");
        Objects.requireNonNull(delegate, "delegate");
        return (indexNodeKey, key) -> {
            if (key.type() != keyType) {
                throw new ReportFormulaException("lookup key type must be " + keyType);
            }
            return delegate.resolve(indexNodeKey, key);
        };
    }
}
