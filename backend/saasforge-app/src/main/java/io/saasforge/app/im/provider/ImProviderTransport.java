package io.saasforge.app.im.provider;

import io.saasforge.app.shared.net.ApprovedHttpsDestinationPolicy;
import io.saasforge.common.http.BoundedPinnedHttpTransport;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class ImProviderTransport implements ImProviderAdapter.Transport {
    private static final int MAX_BODY = 1024 * 1024;
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(12);
    private final Set<String> approvedOrigins;
    private final BoundedPinnedHttpTransport http = new BoundedPinnedHttpTransport();
    private final HttpClient sockets = HttpClient.newBuilder()
            .proxy(ProxySelector.of(null))
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(8)).build();

    ImProviderTransport(Set<String> approvedOrigins) {
        this.approvedOrigins = Set.copyOf(approvedOrigins);
    }

    @Override
    public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body)
            throws IOException, InterruptedException {
        return exchange(method, uri, headers, body, DEFAULT_TIMEOUT);
    }

    @Override
    public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body, Duration timeout)
            throws IOException, InterruptedException {
        return request(method, uri, headers, body, timeout, MAX_BODY, MAX_BODY, false);
    }

    @Override
    public Response download(URI uri, Map<String, String> headers, int maxBytes)
            throws IOException, InterruptedException {
        if (maxBytes < 1 || maxBytes > ImProviderAttachments.MAX_FILE_BYTES + 32) {
            throw new ImProviderAdapter.InvalidAttachment();
        }
        return request("GET", uri, headers, new byte[0], DEFAULT_TIMEOUT, MAX_BODY, maxBytes, true);
    }

    @Override
    public Response upload(URI uri, Map<String, String> headers, byte[] body)
            throws IOException, InterruptedException {
        return upload(uri, headers, body, DEFAULT_TIMEOUT);
    }

    @Override
    public Response upload(URI uri, Map<String, String> headers, byte[] body, Duration timeout)
            throws IOException, InterruptedException {
        return request("POST", uri, headers, body, timeout, ImProviderAttachments.MAX_BATCH_BYTES + 65536, MAX_BODY, true);
    }

    private Response request(String method, URI uri, Map<String, String> headers, byte[] body, Duration timeout,
            int requestLimit, int responseLimit, boolean media) throws IOException, InterruptedException {
        if (!Set.of("GET", "POST", "PUT", "DELETE").contains(method) || body.length > requestLimit
                || timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofSeconds(55)) > 0) {
            throw new IOException("IM_PROVIDER_HTTP_REQUEST_INVALID");
        }
        long startedAt = System.nanoTime();
        try {
            var rule = origin(uri, "https");
            if (!((isVendorHttps(uri.getHost()) || (media && isVendorMedia(uri.getHost())))
                    && (uri.getPort() == -1 || uri.getPort() == 443))
                    && !approvedOrigins.contains(rule)) {
                throw new IOException("IM_PROVIDER_DESTINATION_DENIED");
            }
            var owned = new ApprovedHttpsDestinationPolicy(Set.of(rule), InetAddress::getAllByName);
            String base = uri.toASCIIString().split("\\?", 2)[0];
            var addresses = owned.approve(base).addresses();
            Duration budget = timeout.minusNanos(System.nanoTime() - startedAt);
            if (budget.isZero() || budget.isNegative()) { throw new IOException("IM_PROVIDER_HTTP_DEADLINE"); }
            var request = new BoundedPinnedHttpTransport.Request(uri, addresses, headers, media ? new byte[0] : body,
                    budget, responseLimit, media ? Set.of("content-type", "content-disposition", "location", "x-encrypted-param") : Set.of());
            var response = media ? http.sendBounded(method, request, body, requestLimit, budget, () -> { })
                    : http.send(method, request);
            return new Response(response.status(), response.headers(), response.body());
        } catch (BoundedPinnedHttpTransport.Failure failure) {
            if (Thread.currentThread().isInterrupted()) { throw new InterruptedException(); }
            if (media && "HTTP_RESPONSE_TOO_LARGE".equals(failure.getMessage())) {
                throw new ImProviderAdapter.InvalidAttachment();
            }
            throw new IOException("IM_PROVIDER_HTTP_EXCHANGE_FAILED");
        } catch (RuntimeException failure) {
            if (Thread.currentThread().isInterrupted()) { throw new InterruptedException(); }
            throw new IOException("IM_PROVIDER_HTTP_EXCHANGE_FAILED");
        }
    }

    @Override
    public WebSocket socket(URI uri, WebSocket.Listener listener) throws IOException, InterruptedException {
        String rule = origin(uri, "wss");
        if (!isVendorSocket(uri.getHost())) { throw new IOException("IM_PROVIDER_SOCKET_DESTINATION_DENIED"); }
        var dnsOrigin = "https" + rule.substring(3);
        try {
            new ApprovedHttpsDestinationPolicy(Set.of(dnsOrigin), InetAddress::getAllByName).approve(dnsOrigin);
        } catch (RuntimeException failure) {
            if (Thread.currentThread().isInterrupted()) { throw new InterruptedException(); }
            throw new IOException("IM_PROVIDER_SOCKET_DESTINATION_DENIED");
        }
        var opening = sockets.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(8)).buildAsync(uri, listener);
        try {
            return opening.get(10, TimeUnit.SECONDS);
        } catch (TimeoutException | ExecutionException failure) {
            opening.cancel(true);
            throw new IOException("IM_PROVIDER_SOCKET_OPEN_FAILED");
        } catch (InterruptedException failure) {
            opening.cancel(true);
            throw failure;
        }
    }

    private static String origin(URI uri, String scheme) throws IOException {
        if (uri == null || !scheme.equals(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getFragment() != null || !uri.normalize().equals(uri)
                || uri.toASCIIString().length() > 8192 || ("wss".equals(scheme) && uri.getPort() != -1 && uri.getPort() != 443)) {
            throw new IOException("IM_PROVIDER_DESTINATION_DENIED");
        }
        return scheme + "://" + uri.getHost().toLowerCase(java.util.Locale.ROOT) + ":" + (uri.getPort() == -1 ? 443 : uri.getPort());
    }

    private static boolean isVendorHttps(String host) {
        return Set.of("api.dingtalk.com", "oapi.dingtalk.com", "open.feishu.cn", "open.larksuite.com",
                "accounts.feishu.cn", "accounts.larksuite.com",
                "qyapi.weixin.qq.com", "work.weixin.qq.com", "slack.com", "api.telegram.org", "q.qq.com", "bots.qq.com", "api.sgroup.qq.com",
                "yunzhijia.com", "dev.kdweibo.cn").contains(host)
                || host.matches("[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.yunzhijia\\.com")
                || host.matches("ilinkai[-a-z0-9]{0,30}\\.weixin\\.qq\\.com");
    }

    private static boolean isVendorMedia(String host) {
        return Set.of("files.slack.com", "files-origin.slack.com", "slack-files.com", "dingtalk.com",
                "multimedia.nt.qq.com.cn", "multimedia.nt.qq.com", "c2cpicdw.qpic.cn", "gchat.qpic.cn", "gchatpic.qpic.cn",
                "wework.qpic.cn", "mmbiz.qpic.cn", "p.qpic.cn", "novac2c.cdn.weixin.qq.com").contains(host)
                || host.endsWith(".dingtalk.com") || host.endsWith(".aliyuncs.com");
    }

    private static boolean isVendorSocket(String host) {
        return Set.of("wss-open-connection.dingtalk.com", "wss-open-connection-union.dingtalk.com",
                "api.sgroup.qq.com", "openws.work.weixin.qq.com", "yunzhijia.com", "dev.kdweibo.cn").contains(host)
                || host.matches("[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.yunzhijia\\.com")
                || host.matches("wss(?:-[a-z0-9-]+)?\\.slack\\.com")
                || host.matches("msg-frontier(?:-[a-z0-9-]+)?\\.(?:feishu\\.cn|larksuite\\.com)");
    }
}
