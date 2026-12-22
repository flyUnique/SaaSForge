package io.saasforge.file.adapter.http;

import io.saasforge.common.http.PublicNetworkAddress;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.impl.routing.DefaultRoutePlanner;
import org.apache.hc.client5.http.impl.DefaultSchemePortResolver;
import org.apache.hc.core5.util.Timeout;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Each hop pins approved addresses into the actual socket resolver; system proxies and redirects are disabled. */
public final class HttpFileContentDownloader {
    private final Policy policy;
    public HttpFileContentDownloader(Policy policy) { this.policy = Objects.requireNonNull(policy); }

    public Download download(URI source) {
        var executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            var task = executor.submit(() -> downloadWithinDeadline(source));
            try {
                return task.get(policy.timeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException timeout) {
                task.cancel(true);
                throw failed("URL download failed or timed out");
            } catch (InterruptedException interrupted) {
                task.cancel(true);
                Thread.currentThread().interrupt();
                throw failed("URL download interrupted");
            } catch (java.util.concurrent.ExecutionException failed) {
                if (failed.getCause() instanceof DownloadException rejection) throw rejection;
                throw failed("URL download failed or timed out");
            }
        } finally { executor.shutdownNow(); }
    }

    @SuppressWarnings("deprecation")
    private Download downloadWithinDeadline(URI initial) {
        URI current = initial;
        long deadline = System.nanoTime() + policy.timeout().toNanos();
        for (int hop = 0; hop <= policy.maximumRedirects(); hop++) {
            validateUri(current);
            InetAddress[] addresses;
            try { addresses = InetAddress.getAllByName(current.getHost()); }
            catch (UnknownHostException rejected) { throw failed("URL host resolution failed"); }
            for (var address : addresses) if (!policy.allowPrivateNetwork() && !isPublicDownloadAddress(address)) {
                throw rejected("URL destination address is not allowed");
            }
            if (addresses.length == 0) throw rejected("URL host has no approved address");
            String host = current.getHost();
            DnsResolver resolver = new DnsResolver() {
                @Override public InetAddress[] resolve(String requestedHost) throws UnknownHostException {
                    if (!host.equalsIgnoreCase(requestedHost)) throw new UnknownHostException("unapproved host");
                    return Arrays.copyOf(addresses, addresses.length);
                }
                @Override public String resolveCanonicalHostname(String requestedHost) throws UnknownHostException {
                    resolve(requestedHost); return host;
                }
            };
            long remaining = Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
            if (deadline - System.nanoTime() <= 0) throw failed("URL download failed or timed out");
            var connectionManager = PoolingHttpClientConnectionManagerBuilder.create().setDnsResolver(resolver)
                    .setMaxConnTotal(1).setMaxConnPerRoute(1).build();
            var config = RequestConfig.custom().setRedirectsEnabled(false).setConnectTimeout(Timeout.ofMilliseconds(remaining))
                    .setResponseTimeout(Timeout.ofMilliseconds(remaining)).setConnectionRequestTimeout(Timeout.ofMilliseconds(remaining)).build();
            HttpGet request = new HttpGet(current);
            // Closing/cancelling the actual request also stops a slow/dribbling body at the total deadline.
            var watchdog = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());
            var expiry = watchdog.schedule(request::cancel, remaining, TimeUnit.MILLISECONDS);
            try (var client = HttpClients.custom().setConnectionManager(connectionManager).setDefaultRequestConfig(config)
                    .setRoutePlanner(new DefaultRoutePlanner(DefaultSchemePortResolver.INSTANCE))
                    .disableRedirectHandling().disableAutomaticRetries().disableCookieManagement().disableAuthCaching()
                    .disableContentCompression().disableConnectionState().build()) {
                // ResponseHandler execution drains entities during cleanup. Immediate close is required for byte limits and redirect bodies.
                var response = client.execute(request);
                Hop result;
                try { result = readResponse(response, deadline); }
                finally { response.close(org.apache.hc.core5.io.CloseMode.IMMEDIATE); }
                if (result.download() != null) return result.download();
                if (hop == policy.maximumRedirects()) throw rejected("URL redirect limit exceeded");
                try { current = current.resolve(result.location()); }
                catch (IllegalArgumentException invalid) { throw rejected("URL redirect location is invalid"); }
            } catch (IOException failed) {
                throw failed("URL download failed or timed out");
            } finally {
                expiry.cancel(false); watchdog.shutdownNow();
            }
        }
        throw rejected("URL redirect limit exceeded");
    }

    private Hop readResponse(org.apache.hc.core5.http.ClassicHttpResponse response, long deadline) throws IOException {
        int status = response.getCode();
        if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
            var location = response.getFirstHeader("Location");
            if (location == null) throw rejected("URL redirect location is missing");
            return new Hop(location.getValue(), null);
        }
        if (status != 200) throw new DownloadException("URL download returned an unsupported response", status == 429 || status >= 500);
        if (response.getEntity() == null) throw rejected("URL download returned an unsupported response");
        var encoding = response.getFirstHeader("Content-Encoding");
        if (encoding != null && !"identity".equalsIgnoreCase(encoding.getValue())) throw rejected("URL encoded response is unsupported");
        long length = response.getEntity().getContentLength();
        if (length > policy.maximumBytes()) throw rejected("URL download byte limit exceeded");
        var type = response.getFirstHeader("Content-Type");
        if (type == null) throw rejected("URL content type is required");
        String canonicalType = type.getValue().split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (!canonicalType.matches("[a-z0-9.+-]+/[a-z0-9.+-]+")) throw rejected("URL content type is invalid");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        var body = response.getEntity().getContent();
        {
            byte[] buffer = new byte[8192]; int count;
            while ((count = body.read(buffer)) != -1) {
                if (deadline - System.nanoTime() <= 0) throw failed("URL download failed or timed out");
                if ((long) output.size() + count > policy.maximumBytes()) throw rejected("URL download byte limit exceeded");
                output.write(buffer, 0, count);
            }
        }
        return new Hop(null, new Download(canonicalType, output.toByteArray()));
    }


    private void validateUri(URI uri) {
        if (uri == null || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getRawUserInfo() != null || uri.getHost() == null || uri.getFragment() != null
                || uri.getPort() == 0 || uri.getPort() > 65535) throw rejected("URL protocol or authority is not allowed");
        if (!policy.allowedHosts().contains(uri.getHost().toLowerCase(Locale.ROOT))) throw rejected("URL host is not registered");
    }

    private static boolean isPublicDownloadAddress(InetAddress address) {
        if (!PublicNetworkAddress.isPublicAddress(address)) return false;
        byte[] value = address.getAddress();
        if (value.length != 4) return true;
        // Keep the file source policy's broader IPv4 exclusions.
        int first = value[0] & 255, second = value[1] & 255;
        return !(first == 192 && (second == 0 || second == 2))
                && !(first == 198 && second == 51)
                && !(first == 203 && second == 0);
    }

    public record Download(String contentType, byte[] bytes) {
        public Download {
            contentType = Objects.requireNonNull(contentType);
            bytes = Arrays.copyOf(Objects.requireNonNull(bytes), bytes.length);
        }
        @Override public byte[] bytes() { return Arrays.copyOf(bytes, bytes.length); }
        @Override public String toString() { return "Download[contentType=" + contentType + ", byteCount=" + bytes.length + "]"; }
    }

    private static DownloadException rejected(String message) { return new DownloadException(message, false); }
    private static DownloadException failed(String message) { return new DownloadException(message, true); }
    public static final class DownloadException extends IllegalArgumentException {
        private final boolean retryable;
        private DownloadException(String message, boolean retryable) { super(message); this.retryable = retryable; }
        public boolean retryable() { return retryable; }
    }
    private record Hop(String location, Download download) { }
    public record Policy(Set<String> allowedHosts, long maximumBytes, Duration timeout, int maximumRedirects, boolean allowPrivateNetwork) {
        public Policy {
            allowedHosts = Set.copyOf(Objects.requireNonNull(allowedHosts)).stream().map(value -> value.toLowerCase(Locale.ROOT)).collect(java.util.stream.Collectors.toUnmodifiableSet());
            if (maximumBytes < 1 || maximumBytes > 64L * 1024 * 1024 || timeout == null || timeout.toMillis() < 1
                    || timeout.compareTo(Duration.ofSeconds(120)) > 0 || maximumRedirects < 0 || maximumRedirects > 5) {
                throw new IllegalArgumentException("URL download policy exceeds limits");
            }
        }
    }
}
