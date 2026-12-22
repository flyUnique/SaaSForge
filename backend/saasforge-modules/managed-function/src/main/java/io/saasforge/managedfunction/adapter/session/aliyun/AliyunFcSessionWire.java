package io.saasforge.managedfunction.adapter.session.aliyun;

import com.aliyun.tea.TeaException;
import com.aliyun.tea.okhttp.ClientHelper;
import com.aliyun.teautil.models.RuntimeOptions;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.port.ManagedFunctionControlPlaneCredentials;
import io.saasforge.managedfunction.port.ManagedFunctionSessionAuthority.Action;
import okhttp3.OkHttpClient;

import java.io.IOException;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Gives the generated client one bounded network exchange through Tea's version-pinned client registry. */
final class AliyunFcSessionWire implements AutoCloseable {
    private static final long MAX_RESPONSE = 2L * 1024 * 1024;
    private final OkHttpClient client;
    private final AtomicBoolean dispatched = new AtomicBoolean();
    private final String cacheKey;
    private final char[] keyId;
    private final char[] secret;
    private final char[] token;

    AliyunFcSessionWire(RuntimeOptions options, OkHttpClient transport, Clock clock, Instant cutoff, long timeoutMillis,
            String endpoint, ManagedFunctionTargetSnapshot target, Action action, String sessionId,
            ManagedFunctionControlPlaneCredentials material, Runnable permit) {
        keyId = material.copyAccessKeyId();
        secret = material.copyAccessKeySecret();
        token = material.copySecurityToken();
        String base = "/2023-03-30/functions/" + target.functionName() + "/sessions";
        String path = switch (action) {
            case CREATE, LIST -> base;
            case PAUSE -> base + "/" + sessionId + "/pause";
            case RESUME -> base + "/" + sessionId + "/resume";
            default -> base + "/" + sessionId;
        };
        String method = switch (action) {
            case CREATE -> "POST";
            case INSPECT, LIST -> "GET";
            case TERMINATE -> "DELETE";
            case RENEW, PAUSE, RESUME -> "PUT";
        };
        // This reserved marker cannot be parsed as a network proxy if Tea changes its client key.
        String marker = "saasforge-fc:" + UUID.randomUUID();
        cacheKey = endpoint + ":-1:" + marker + ":" + timeoutMillis + ":" + timeoutMillis + ":false";
        client = transport.newBuilder().proxy(Proxy.NO_PROXY)
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .connectTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                .addNetworkInterceptor(chain -> {
                    var request = chain.request();
                    var url = request.url();
                    if (!method.equals(request.method()) || !endpoint.equals(url.host())
                            || !url.isHttps() || url.port() != 443 || !path.equals(url.encodedPath())
                            || !java.util.Objects.equals(target.qualifier(), url.queryParameter("qualifier"))
                            || action == Action.LIST && !java.util.Objects.equals(sessionId, url.queryParameter("sessionId"))
                            || !clock.instant().isBefore(cutoff) || !dispatched.compareAndSet(false, true)) {
                        throw new IOException("FC_SESSION_WIRE_DENIED");
                    }
                    try {
                        permit.run();
                    } catch (RuntimeException denied) {
                        dispatched.set(false);
                        throw denied;
                    }
                    var response = chain.proceed(request.newBuilder().header("Accept-Encoding", "identity").build());
                    if (response.isRedirect()) {
                        response.close();
                        throw new IOException("FC_SESSION_REDIRECT_REFUSED");
                    }
                    String encoding = response.header("Content-Encoding", "identity");
                    if (!"identity".equalsIgnoreCase(encoding)) {
                        response.close();
                        throw new IOException("FC_SESSION_CONTENT_ENCODING_REFUSED");
                    }
                    var body = response.peekBody(MAX_RESPONSE + 1).bytes();
                    var text = new String(body, java.nio.charset.StandardCharsets.UTF_8);
                    if (body.length > MAX_RESPONSE || echoes(text)
                            || response.headers().names().stream().anyMatch(name -> echoes(name)
                                || response.headers(name).stream().anyMatch(this::echoes))) {
                        response.close();
                        throw new IOException("FC_SESSION_RESPONSE_REFUSED");
                    }
                    return response;
                }).build();
        int sdkTimeout = Math.toIntExact(timeoutMillis);
        options.setHttpProxy(null).setSocks5Proxy(null).setHttpsProxy(marker)
                .setConnectTimeout(sdkTimeout).setReadTimeout(sdkTimeout).setIgnoreSSL(false)
                .setAutoretry(false).setMaxAttempts(1);
        if (ClientHelper.clients.putIfAbsent(cacheKey, client) != null) {
            throw new IllegalStateException("FC_SESSION_WIRE_ALREADY_REGISTERED");
        }
    }

    private boolean echoes(String value) {
        return contains(value, keyId) || contains(value, secret) || token != null && contains(value, token);
    }

    private static boolean contains(String text, char[] value) {
        for (int start = 0; start <= text.length() - value.length; start++) {
            int offset = 0;
            while (offset < value.length && text.charAt(start + offset) == value[offset]) offset++;
            if (offset == value.length) return true;
        }
        return false;
    }

    Exception safeFailure(Exception failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof TeaException tea && tea.getStatusCode() != null) {
                var safe = new TeaException();
                safe.setStatusCode(tea.getStatusCode());
                safe.setMessage("FC_SESSION_REQUEST_REJECTED");
                return safe;
            }
        }
        return dispatched.get() ? new SocketTimeoutException("FC_SESSION_EFFECT_UNCONFIRMED")
                : new IllegalArgumentException("FC_SESSION_WIRE_DENIED");
    }

    @Override
    public void close() {
        ClientHelper.clients.remove(cacheKey, client);
        Arrays.fill(keyId, '\0');
        Arrays.fill(secret, '\0');
        if (token != null) Arrays.fill(token, '\0');
    }
}
