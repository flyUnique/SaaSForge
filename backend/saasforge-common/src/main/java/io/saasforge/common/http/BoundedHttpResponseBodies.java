package io.saasforge.common.http;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/** Enforces a response budget while receiving bytes, before an unbounded array can be allocated. */
public final class BoundedHttpResponseBodies {
    private BoundedHttpResponseBodies() {
    }

    public static HttpResponse.BodyHandler<byte[]> bytes(int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("Response byte limit must be positive");
        }
        return info -> new Subscriber(limit);
    }

    /** HttpClient may wrap subscriber failures in another IOException. */
    public static boolean exceedsBudget(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ResponseTooLargeException) return true;
            if (cause == cause.getCause()) break;
        }
        return false;
    }

    private static final class ResponseTooLargeException extends IOException {
        private ResponseTooLargeException() { super("Response exceeded its byte budget"); }
    }

    private static final class Subscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private final int limit;
        private Flow.Subscription subscription;
        private long received;
        private boolean failed;

        private Subscriber(int limit) {
            this.limit = limit;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return delegate.getBody();
        }

        @Override
        public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            delegate.onSubscribe(value);
        }

        @Override
        public void onNext(List<ByteBuffer> items) {
            if (failed) {
                return;
            }
            for (ByteBuffer item : items) {
                received += item.remaining();
                if (received > limit) {
                    failed = true;
                    subscription.cancel();
                    delegate.onError(new ResponseTooLargeException());
                    return;
                }
            }
            delegate.onNext(items);
        }

        @Override
        public void onError(Throwable error) {
            if (!failed) {
                failed = true;
                delegate.onError(error);
            }
        }

        @Override
        public void onComplete() {
            if (!failed) {
                delegate.onComplete();
            }
        }
    }
}
