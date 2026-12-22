package io.saasforge.esign.adapter.provider.esignbao;

import io.saasforge.common.http.BoundedDnsLookup;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.common.http.PublicNetworkAddress;
import io.saasforge.esign.application.EsignException;

import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;

public final class EsignbaoOpenApiTransport {
    private static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;

    private final BoundedPinnedHttpTransport http;
    private final Addresses addresses;

    public EsignbaoOpenApiTransport() {
        this(new BoundedPinnedHttpTransport(), (host, timeout) -> {
            List<InetAddress> resolved = BoundedDnsLookup.resolve(host, timeout);
            if (resolved.isEmpty() || !resolved.stream().allMatch(PublicNetworkAddress::isPublicAddress)) {
                throw EsignException.fileAccessDenied();
            }
            return resolved;
        });
    }

    EsignbaoOpenApiTransport(BoundedPinnedHttpTransport http, Addresses addresses) {
        this.http = http;
        this.addresses = addresses;
    }

    BoundedPinnedHttpTransport.Response send(String method, URI target, Map<String, String> headers, byte[] body,
            Duration timeout, Runnable admit) {
        HttpsOrigins.canonical(target);
        long started = System.nanoTime();
        final List<InetAddress> approved;
        try {
            approved = addresses.resolve(target.getHost(), timeout);
        } catch (EsignException exception) {
            throw exception;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw EsignException.providerUnavailable();
        } catch (Exception exception) {
            throw EsignException.providerUnavailable();
        }
        Duration remaining = timeout.minusNanos(System.nanoTime() - started);
        if (remaining.isNegative() || remaining.isZero()) throw EsignException.providerUnavailable();
        var request = new BoundedPinnedHttpTransport.Request(target, approved, headers, body, remaining, MAX_RESPONSE_BYTES);
        return http.sendBounded(method, request, body, BoundedPinnedHttpTransport.MAX_REQUEST_BYTES, remaining, admit);
    }

    @FunctionalInterface
    interface Addresses {
        List<InetAddress> resolve(String host, Duration timeout) throws Exception;
    }
}
