package io.saasforge.fileparsing.adapter.capability;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class PdfRenderPermitLeaseTest {

    @Test
    void cancelledCallerReleasesOnceAndPreventsTheTaskFromTakingOwnership() {
        AtomicInteger closes = new AtomicInteger();
        PdfRenderPermitLease lease = new PdfRenderPermitLease(closes::incrementAndGet);

        lease.releaseFromCaller();

        assertThat(lease.tryTransferToTask()).isFalse();
        lease.releaseFromCaller();
        assertThat(closes).hasValue(1);
    }

    @Test
    void taskOwnershipPreventsTheCallerFromReleasingThePermit() {
        AtomicInteger closes = new AtomicInteger();
        PdfRenderPermitLease lease = new PdfRenderPermitLease(closes::incrementAndGet);

        assertThat(lease.tryTransferToTask()).isTrue();
        lease.releaseFromCaller();
        assertThat(closes).hasValue(0);

        lease.releaseFromTask();
        lease.releaseFromTask();
        assertThat(closes).hasValue(1);
    }
}
