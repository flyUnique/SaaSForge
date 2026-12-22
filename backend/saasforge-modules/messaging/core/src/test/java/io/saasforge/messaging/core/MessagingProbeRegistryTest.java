package io.saasforge.messaging.core;

import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.BrokerProbeHandle;
import io.saasforge.metadata.MetadataOwner;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MessagingProbeRegistryTest {
    private final ConnectionAccess access = new ConnectionAccess(31L, 32L, MetadataOwner.app(11L),
            MessagingTestTargets.settings(MessageBrokerType.ROCKETMQ), BrokerCredentials::none);
    private final BrokerClientFactory factory = mock(BrokerClientFactory.class);
    private final BrokerProbeHandle handle = mock(BrokerProbeHandle.class);

    @Test void pendingCleanupRetainsCapacityAndRetriesOnlyTheOriginalHandle() {
        when(factory.openProbe(access)).thenReturn(handle);
        doThrow(new IllegalStateException("startup failed")).when(handle).check();
        doThrow(new IllegalStateException("transport close failed")).doNothing().when(handle).close();
        try (var probes = new MessagingProbeRegistry(1)) {
            assertThatThrownBy(() -> probes.probe(factory, access)).hasMessage("MESSAGING_PROBE_CLOSE_PENDING");
            assertThatThrownBy(() -> probes.probe(factory, access)).hasMessage("MESSAGING_PROBE_UNAVAILABLE");
            probes.retryPending();
            probes.retryPending();
            verify(handle).check();
            verify(handle, times(2)).close();
            verify(factory).openProbe(access);
            var next = mock(BrokerProbeHandle.class);
            when(factory.openProbe(access)).thenReturn(next);
            probes.probe(factory, access);
            verify(next).check();
            verify(next).close();
        }
    }

    @Test void concurrentChecksAreBoundedAndMaintenanceDoesNotCloseAnInFlightProbe() throws Exception {
        when(factory.openProbe(access)).thenReturn(handle);
        var checking = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
            checking.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("probe latch timed out");
            return null;
        }).when(handle).check();
        try (var probes = new MessagingProbeRegistry(1); var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            var checkingProbe = worker.submit(() -> probes.probe(factory, access));
            try {
                assertThat(checking.await(5, TimeUnit.SECONDS)).isTrue();
                probes.retryPending();
                assertThatThrownBy(() -> probes.probe(factory, access)).hasMessage("MESSAGING_PROBE_UNAVAILABLE");
                verify(handle, times(0)).close();
            } finally { release.countDown(); }
            checkingProbe.get(5, TimeUnit.SECONDS);
            verify(handle).close();
            verify(factory).openProbe(access);
        }
    }

    @Test void shutdownPreservesAnInFlightProbeAndRetriesItsLateCloseFailure() {
        when(factory.openProbe(access)).thenReturn(handle);
        try (var probes = new MessagingProbeRegistry(1)) {
            doAnswer(call -> {
                probes.close();
                verify(handle, times(0)).close();
                return null;
            }).when(handle).check();
            doThrow(new IllegalStateException("transport close failed")).doNothing().when(handle).close();
            probes.probe(factory, access);
            verify(handle, times(2)).close();
            assertThatThrownBy(() -> probes.probe(factory, access)).hasMessage("MESSAGING_PROBE_UNAVAILABLE");
            verify(factory).openProbe(access);
        }
    }
}
