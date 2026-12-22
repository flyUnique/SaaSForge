package io.saasforge.ledger.port;

import io.saasforge.ledger.core.LedgerDefinition;
import java.util.List;

public interface LedgerDefinitionProvider {
    List<LedgerDefinition> definitions();
}
