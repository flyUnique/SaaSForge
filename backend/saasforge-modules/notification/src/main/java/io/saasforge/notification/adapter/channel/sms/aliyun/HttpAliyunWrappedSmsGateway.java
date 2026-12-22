package io.saasforge.notification.adapter.channel.sms.aliyun;

import io.saasforge.common.http.BoundedDnsLookup;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.common.http.PublicNetworkAddress;
import io.saasforge.notification.port.AliyunWrappedSmsCredentialPort;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendFailureDisposition;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsResponse;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsRoute;
import tools.jackson.databind.ObjectMapper;

import java.net.InetAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;

public class HttpAliyunWrappedSmsGateway implements AliyunWrappedSmsGateway {

    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;

    private final AliyunWrappedSmsProperties properties;
    private final AliyunWrappedSmsCredentialPort credentials;
    private final BoundedPinnedHttpTransport transport;
    private final BiFunction<URI, Duration, List<InetAddress>> addresses;
    private final Clock clock;
    private final Map<String, AliyunWrappedSmsRoute> routes;

    public HttpAliyunWrappedSmsGateway(AliyunWrappedSmsProperties properties, AliyunWrappedSmsCredentialPort credentials,
            Clock clock) {
        this(properties, credentials, new BoundedPinnedHttpTransport(), HttpAliyunWrappedSmsGateway::publicAddresses, clock);
    }

    public HttpAliyunWrappedSmsGateway(AliyunWrappedSmsProperties properties, AliyunWrappedSmsCredentialPort credentials,
            BoundedPinnedHttpTransport transport, BiFunction<URI, Duration, List<InetAddress>> addresses, Clock clock) {
        this.properties = Objects.requireNonNull(properties);
        this.credentials = Objects.requireNonNull(credentials);
        this.transport = Objects.requireNonNull(transport);
        this.addresses = Objects.requireNonNull(addresses);
        this.clock = Objects.requireNonNull(clock);
        properties.validate();
        var configured = new LinkedHashMap<String, AliyunWrappedSmsRoute>();
        if (properties.isEnabled()) {
            var domestic = properties.route(false);
            configured.put(domestic.route(), domestic);
            if (properties.isGlobalEnabled()) {
                var global = properties.route(true);
                configured.put(global.route(), global);
            }
        }
        this.routes = Map.copyOf(configured);
    }

    @Override
    public boolean ready(String route) {
        var registered = routes.get(route);
        return registered != null && credentials.ready(registered);
    }

    @Override
    public AliyunWrappedSmsResponse send(String route, SendMessageCommand command, NotificationProviderExecution execution,
            AliyunWrappedSmsRequest request) {
        var registered = routes.get(route);
        if (registered == null || execution == null) return AliyunWrappedSmsResponse.rejected("SMS_CREDENTIAL_EXECUTION_REQUIRED");

        boolean global = AliyunWrappedGlobalSmsSender.PROVIDER_ROUTE.equals(route);
        String wireRecipient = global ? request.to() : request.phoneNumbers();
        if (wireRecipient == null || wireRecipient.isBlank() || (global ? request.phoneNumbers() : request.to()) != null) {
            return AliyunWrappedSmsResponse.rejected("SMS_CREDENTIAL_RECIPIENT_MISMATCH");
        }

        URI effective;
        try {
            effective = request.requestEndpoint() == null || request.requestEndpoint().isBlank()
                    ? properties.endpointUri() : URI.create(request.requestEndpoint());
            if (!registered.equals(properties.route(global))
                    || !AliyunWrappedSmsProperties.endpointIdentity(registered.endpoint()).equals(AliyunWrappedSmsProperties.endpointIdentity(effective))
                    || !registered.apiCode().equals(request.apiCode())) {
                return AliyunWrappedSmsResponse.rejected("SMS_CREDENTIAL_TARGET_MISMATCH");
            }
        } catch (IllegalArgumentException invalid) {
            return AliyunWrappedSmsResponse.rejected("SMS_CREDENTIAL_TARGET_MISMATCH");
        }

        return credentials.send(registered, command, execution, wireRecipient, (token, deadline, admitDispatch) ->
                sendAuthorized(effective, request, token, deadline, admitDispatch));
    }

    private AliyunWrappedSmsResponse sendAuthorized(URI endpoint, AliyunWrappedSmsRequest request, String token,
            Instant deadline, Runnable admitDispatch) {
        BoundedPinnedHttpTransport.Request wire;
        Map<String, Object> payload;
        try {
            var now = clock.instant();
            if (!now.isBefore(deadline)) return preDispatchFailure();
            var budget = Duration.between(now, deadline);
            var cutoff = properties.getRequestTimeout().compareTo(budget) < 0
                    ? now.plus(properties.getRequestTimeout()) : deadline;
            payload = payload(request);
            byte[] unsignedBody = JSON.writeValueAsBytes(payload);
            // A JSON string needs at most six escaped bytes per UTF-16 unit, plus the token field framing.
            if (unsignedBody.length + 6L * token.length() + 16 > BoundedPinnedHttpTransport.MAX_REQUEST_BYTES) {
                return preDispatchFailure();
            }
            var approved = addresses.apply(endpoint, Duration.between(now, cutoff));
            wire = new BoundedPinnedHttpTransport.Request(endpoint, approved, Map.of("Content-Type", "application/json"),
                    new byte[0], Duration.between(clock.instant(), cutoff), MAX_RESPONSE_BYTES);
        } catch (RuntimeException invalid) {
            return preDispatchFailure();
        }

        try {
            var reply = transport.post(wire, admitDispatch, () -> {
                payload.put("token", token);
                return JSON.writeValueAsBytes(payload);
            });
            if (reply.status() < 200 || reply.status() >= 300) {
                return knownRejection("HTTP_" + reply.status());
            }
            return parseResponse(reply.body(), request, token);
        } catch (BoundedPinnedHttpTransport.Failure failure) {
            if ("HTTP_CONNECTION_NOT_ESTABLISHED".equals(failure.getMessage())
                    || "HTTP_REQUEST_NOT_SENT".equals(failure.getMessage())) return preDispatchFailure();
            Integer status = failure.statusCode();
            return status != null && (status < 200 || status >= 300)
                    ? knownRejection("HTTP_" + status) : AliyunWrappedSmsResponse.unknown();
        }
    }

    private static Map<String, Object> payload(AliyunWrappedSmsRequest request) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("apiCode", request.apiCode());
        putIfText(payload, "phoneNumbers", request.phoneNumbers());
        putIfText(payload, "signName", request.signName());
        putIfText(payload, "templateCode", request.templateCode());
        putIfText(payload, "templateParam", request.templateParam());
        putIfText(payload, "to", request.to());
        putIfText(payload, "from", request.from());
        putIfText(payload, "message", request.message());
        putIfText(payload, "type", request.type());
        putIfText(payload, "taskId", request.taskId());
        if (request.validityPeriod() != null) payload.put("validityPeriod", request.validityPeriod());
        putIfText(payload, "channelId", request.channelId());
        putIfText(payload, "region", request.region());
        putIfText(payload, "endpointOverride", request.endpointOverride());
        return payload;
    }

    private static void putIfText(Map<String, Object> payload, String key, String value) {
        if (value != null && !value.isBlank()) payload.put(key, value);
    }

    private static AliyunWrappedSmsResponse parseResponse(byte[] body, AliyunWrappedSmsRequest request, String token) {
        try {
            var root = JSON.readTree(body);
            var value = root.path("code");
            if (!value.isString() && !value.isIntegralNumber()) return AliyunWrappedSmsResponse.unknown();
            String code = value.asString().trim();
            if (code.isEmpty() || "UNKNOWN".equalsIgnoreCase(code)) return AliyunWrappedSmsResponse.unknown();
            if ("200".equals(code)) return new AliyunWrappedSmsResponse("200", null, null);
            return knownRejection(code.matches("[0-9]{1,6}") && !token.contains(code)
                    && !contains(request.message(), code) && !contains(request.templateParam(), code) ? code : "REJECTED");
        } catch (RuntimeException invalid) {
            return AliyunWrappedSmsResponse.unknown();
        }
    }

    private static boolean contains(String value, String code) {
        return value != null && value.contains(code);
    }

    private static AliyunWrappedSmsResponse knownRejection(String code) {
        return new AliyunWrappedSmsResponse(code, "SMS_SEND_FAILED", SendFailureDisposition.RETRYABLE);
    }

    private static AliyunWrappedSmsResponse preDispatchFailure() {
        return new AliyunWrappedSmsResponse("REQUEST_FAILED", "SMS_WRAPPER_PRE_DISPATCH_FAILED", SendFailureDisposition.RETRYABLE);
    }

    private static List<InetAddress> publicAddresses(URI uri, Duration timeout) {
        try {
            var resolved = BoundedDnsLookup.resolve(uri.getHost(), timeout);
            if (resolved.isEmpty() || resolved.stream().anyMatch(address -> !PublicNetworkAddress.isPublicAddress(address))) {
                throw new IllegalArgumentException("SMS_WRAPPER_DESTINATION_DENIED");
            }
            return resolved;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalArgumentException("SMS_WRAPPER_DESTINATION_UNAVAILABLE");
        } catch (Exception invalid) {
            throw new IllegalArgumentException("SMS_WRAPPER_DESTINATION_UNAVAILABLE");
        }
    }
}
