package io.saasforge.file.port;

import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Target;

/** Registered owner target selection. Implemented by application wiring, never by deployment defaults. */
public interface StorageTargetAdmission {
    Target currentTarget(Execution execution);

    /** Runs in the independent reservation transaction; lock live tenant and registered resource here. */
    void requireReservation(Execution execution, Target target);
}
