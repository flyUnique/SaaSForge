package io.saasforge.app.shared.net;

import io.saasforge.common.http.PublicNetworkAddress;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

public final class ApprovedHttpsDestinationPolicy {
    private static void require(boolean condition, String code) {
        if (!condition) {
            throw new IllegalStateException(code);
        }
    }

    private final Set<String> approvedOrigins;
    private final Resolver resolver;

    public ApprovedHttpsDestinationPolicy(Set<String> approvedOrigins, Resolver resolver) {
        this.approvedOrigins = Set.copyOf(approvedOrigins);
        this.resolver = resolver;
    }

    public record Destination(URI uri, List<InetAddress> addresses) {
        public Destination {
            addresses = List.copyOf(addresses);
        }
    }

    @FunctionalInterface
    public interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    public Destination approve(String destination) {
        URI uri;
        try {
            uri = URI.create(destination);
        } catch (RuntimeException invalid) {
            throw new IllegalStateException("HTTPS_DESTINATION_DENIED");
        }
        require(
                "https".equals(uri.getScheme())
                        && uri.getHost() != null
                        && uri.getUserInfo() == null
                        && uri.getFragment() == null
                        && uri.getQuery() == null
                        && uri.normalize().equals(uri),
                "HTTPS_DESTINATION_DENIED");
        String origin =
                "https://"
                        + uri.getHost().toLowerCase(Locale.ROOT)
                        + ":"
                        + (uri.getPort() == -1 ? 443 : uri.getPort());
        require(approvedOrigins.contains(origin), "HTTPS_DESTINATION_DENIED");
        FutureTask<InetAddress[]> lookup = new FutureTask<>(() -> resolver.resolve(uri.getHost()));
        Thread.startVirtualThread(lookup);
        try {
            InetAddress[] addresses = lookup.get(2, TimeUnit.SECONDS);
            require(
                    addresses != null
                            && addresses.length > 0
                            && Arrays.stream(addresses)
                                    .allMatch(PublicNetworkAddress::isPublicAddress),
                    "HTTPS_DESTINATION_DENIED");
            return new Destination(uri, List.of(addresses));
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("HTTPS_DNS_UNAVAILABLE");
        } catch (java.util.concurrent.ExecutionException
                | java.util.concurrent.TimeoutException failure) {
            throw new IllegalStateException("HTTPS_DNS_UNAVAILABLE");
        } finally {
            lookup.cancel(true);
        }
    }
}
