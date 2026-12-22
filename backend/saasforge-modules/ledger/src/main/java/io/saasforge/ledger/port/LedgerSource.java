package io.saasforge.ledger.port;

import io.saasforge.ledger.core.LedgerDefinition;
import io.saasforge.ledger.core.LedgerModel.Loaded;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.security.SecurityContext;
import java.util.Map;

/** Implementations must authorize current row scope on EVERY call and capture a consistent, complete bounded result. */
public interface LedgerSource {
    String key();
    void authorize(SecurityContext context, LedgerDefinition definition, Map<String, ReportScalar> parameters);
    default void authorizeSnapshot(SecurityContext context, LedgerDefinition definition, Map<String, ReportScalar> parameters, String sourceStamp) {
        authorize(context, definition, parameters);
    }
    Loaded load(SecurityContext context, LedgerDefinition definition, Map<String, ReportScalar> parameters, int maximumRows);
}
