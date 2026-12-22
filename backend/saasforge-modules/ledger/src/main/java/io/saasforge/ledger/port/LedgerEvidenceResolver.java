package io.saasforge.ledger.port;

import io.saasforge.ledger.core.LedgerModel.EvidenceRef;
import io.saasforge.ledger.core.LedgerModel.Lineage;
import io.saasforge.security.SecurityContext;

/** Return the exact historical version or fail; no current-version substitution or storage URLs. */
public interface LedgerEvidenceResolver {
    String key();
    boolean canRead(SecurityContext context, EvidenceRef reference);
    Lineage resolve(SecurityContext context, EvidenceRef reference, int maximumNodes);
}
