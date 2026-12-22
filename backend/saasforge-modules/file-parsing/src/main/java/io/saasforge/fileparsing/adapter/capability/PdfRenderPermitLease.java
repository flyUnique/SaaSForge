package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/** Transfers one PDF render permit from the submitting thread to the render task. */
public final class PdfRenderPermitLease {

    private final FileParseWorkloadGuard.PdfRenderPermit permit;
    private final AtomicReference<Owner> owner = new AtomicReference<>(Owner.CALLER);

    public PdfRenderPermitLease(FileParseWorkloadGuard.PdfRenderPermit permit) {
        this.permit = Objects.requireNonNull(permit, "permit must not be null");
    }

    public boolean tryTransferToTask() {
        return owner.compareAndSet(Owner.CALLER, Owner.TASK);
    }

    public void releaseFromCaller() {
        release(Owner.CALLER);
    }

    public void releaseFromTask() {
        release(Owner.TASK);
    }

    private void release(Owner expectedOwner) {
        if (owner.compareAndSet(expectedOwner, Owner.RELEASED)) {
            permit.close();
        }
    }

    private enum Owner {
        CALLER,
        TASK,
        RELEASED
    }
}
