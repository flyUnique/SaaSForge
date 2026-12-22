package io.saasforge.common.http;

import org.junit.jupiter.api.Test;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BoundedHttpResponseBodiesTest {
    @Test
    void acceptsExactBudgetAndRejectsOversizedChunkWithoutAccumulatingIt() {
        var exact = BoundedHttpResponseBodies.bytes(4).apply(null);
        exact.onSubscribe(subscription(new AtomicBoolean()));
        exact.onNext(List.of(ByteBuffer.wrap(new byte[]{1, 2}), ByteBuffer.wrap(new byte[]{3, 4})));
        exact.onComplete();
        assertThat(exact.getBody().toCompletableFuture().join()).containsExactly(1, 2, 3, 4);

        var cancelled = new AtomicBoolean();
        var oversized = BoundedHttpResponseBodies.bytes(4).apply(null);
        oversized.onSubscribe(subscription(cancelled));
        oversized.onNext(List.of(ByteBuffer.wrap(new byte[3])));
        oversized.onNext(List.of(ByteBuffer.wrap(new byte[2])));
        assertThat(cancelled).isTrue();
        assertThatThrownBy(() -> oversized.getBody().toCompletableFuture().join())
                .satisfies(error -> assertThat(BoundedHttpResponseBodies.exceedsBudget(error)).isTrue());
    }

    @Test
    void refusesInvalidLimitsAndDoesNotMisclassifyNetworkErrors() {
        assertThatThrownBy(() -> BoundedHttpResponseBodies.bytes(0)).isInstanceOf(IllegalArgumentException.class);
        assertThat(BoundedHttpResponseBodies.exceedsBudget(new java.io.IOException("reset"))).isFalse();
    }

    private Flow.Subscription subscription(AtomicBoolean cancelled) {
        return new Flow.Subscription() {
            public void request(long n) { }
            public void cancel() { cancelled.set(true); }
        };
    }
}
