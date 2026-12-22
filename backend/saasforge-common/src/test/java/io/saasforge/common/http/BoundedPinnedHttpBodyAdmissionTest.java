package io.saasforge.common.http;

import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mockConstruction;

class BoundedPinnedHttpBodyAdmissionTest {
    @Test
    void aRefusedDispatchCannotMaterializeTheHttpEntity() {
        var request = new BoundedPinnedHttpTransport.Request(URI.create("https://fixture.test/sms"),
                List.of(InetAddress.getLoopbackAddress()), Map.of(), new byte[]{1}, Duration.ofSeconds(1), 1024);
        try (var entities = mockConstruction(ByteArrayEntity.class)) {
            assertThatThrownBy(() -> new BoundedPinnedHttpTransport().post(request, () -> {
                throw new IllegalStateException("FIXTURE_DISPATCH_DENIED");
            })).hasMessage("FIXTURE_DISPATCH_DENIED");
            assertThat(entities.constructed()).isEmpty();
        }
    }

    @Test
    void lazyBodyFailureAfterAdmissionIsKnownUnsent() {
        var request = new BoundedPinnedHttpTransport.Request(URI.create("https://fixture.test/sms"),
                List.of(InetAddress.getLoopbackAddress()), Map.of(), new byte[0], Duration.ofSeconds(1), 1024);
        var admitted = new java.util.concurrent.atomic.AtomicBoolean();
        assertThatThrownBy(() -> new BoundedPinnedHttpTransport().post(request, () -> admitted.set(true), () -> {
            assertThat(admitted).isTrue();
            throw new IllegalArgumentException("FIXTURE_BODY_FAILURE");
        })).isInstanceOf(BoundedPinnedHttpTransport.Failure.class).hasMessage("HTTP_REQUEST_NOT_SENT");
    }
}
