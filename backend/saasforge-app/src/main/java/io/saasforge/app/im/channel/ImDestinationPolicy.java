package io.saasforge.app.im.channel;

import io.saasforge.app.shared.net.ApprovedHttpsDestinationPolicy;
import io.saasforge.im.core.ImException;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Set;

/** Module error vocabulary over the shared approved-origin and bounded public-DNS policy. */
public final class ImDestinationPolicy {
    private final ApprovedHttpsDestinationPolicy policy;

    public ImDestinationPolicy(Set<String> origins, Resolver resolver) {
        policy = new ApprovedHttpsDestinationPolicy(origins, resolver::resolve);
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
        try {
            var approved = policy.approve(destination);
            return new Destination(approved.uri(), approved.addresses());
        } catch (IllegalStateException failure) {
            if ("HTTPS_DESTINATION_DENIED".equals(failure.getMessage())) {
                throw new ImException("IM_DESTINATION_DENIED");
            }
            throw new IllegalStateException("IM_DNS_UNAVAILABLE", failure);
        }
    }
}
