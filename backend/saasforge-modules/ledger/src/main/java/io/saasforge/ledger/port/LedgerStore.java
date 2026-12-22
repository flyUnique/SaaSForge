package io.saasforge.ledger.port;

import io.saasforge.ledger.core.LedgerModel.Snapshot;
import io.saasforge.ledger.core.LedgerModel.View;
import java.util.Optional;

public interface LedgerStore {
    Optional<Snapshot> findRequest(long app, long tenant, long actor, String key);
    Snapshot save(Snapshot snapshot);
    Optional<Snapshot> snapshot(long app, long tenant, long actor, long id);
    View saveView(View view);
    Optional<View> view(long app, long tenant, long actor, long id);
}
