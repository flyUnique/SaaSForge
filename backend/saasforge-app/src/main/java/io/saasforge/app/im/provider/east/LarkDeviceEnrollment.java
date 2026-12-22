package io.saasforge.app.im.provider.east;

import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import io.saasforge.app.im.provider.ImProviderEnrollment.Challenge;
import io.saasforge.app.im.provider.ImProviderEnrollment.Phase;
import io.saasforge.app.im.provider.ImProviderEnrollment.Status;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

import static io.saasforge.app.im.provider.east.EastImProtocol.JSON;
import static io.saasforge.app.im.provider.east.EastImProtocol.bytes;
import static io.saasforge.app.im.provider.east.EastImProtocol.value;

final class LarkDeviceEnrollment {
    private static final String UNAVAILABLE = "IM_LARK_ENROLLMENT_UNAVAILABLE";
    private static final String PATH = "/oauth/v1/app/registration";
    private static final String LAUNCHER = "/page/launcher";
    private static final URI DOMESTIC = URI.create("https://accounts.feishu.cn" + PATH);
    private static final URI INTERNATIONAL = URI.create("https://accounts.larksuite.com" + PATH);
    private static final Set<String> LAUNCHER_HOSTS = Set.of(
            "accounts.feishu.cn", "accounts.larksuite.com", "open.feishu.cn", "open.larksuite.com");
    private static final String ADDONS = """
            {"preset":false,"scopes":{"tenant":["im:message.p2p_msg:readonly","im:message:send_as_bot"]},
             "events":{"items":{"tenant":["im.message.receive_v1"]}}}
            """;
    private static final Pattern APPLICATION = Pattern.compile("cli_[A-Za-z0-9_-]{1,124}");
    private static final Pattern SCANNER = Pattern.compile("ou_[A-Za-z0-9_-]{1,128}");
    private static final Pattern INSTRUCTION = Pattern.compile("/connect [a-f0-9]{32}");
    private final String brand;
    private final String origin;
    private final Clock clock;

    LarkDeviceEnrollment(String brand, String origin, Clock clock) {
        this.brand = brand;
        this.origin = origin;
        this.clock = clock;
    }

    Challenge start(Transport transport) {
        var now = clock.instant();
        var response = exchange(transport, DOMESTIC, Map.of("action", "begin", "archetype", "PersonalAgent",
                "auth_method", "client_secret", "request_user_info", "open_id tenant_brand"));
        JsonNode data = parse(response);
        String device = value(data, "device_code");
        if (response.status() != 200 || !value(data, "error").isEmpty() || !validDevice(device)) {
            throw new IllegalStateException(UNAVAILABLE);
        }
        int expiry = data.path("expire_in").asInt(0);
        if (expiry <= 0) {
            expiry = data.path("expires_in").asInt(600);
        }
        int interval = interval(data.path("interval").asInt(5));
        String publicUrl = launcher(value(data, "verification_uri_complete"), device);
        return new Challenge(publicUrl, scanState(device, false, interval, now.getEpochSecond()),
                now.plusSeconds(Math.min(expiry > 0 ? expiry : 600, 900)));
    }

    Status poll(String state, String pin, Transport transport, ProofVerifier verifier) {
        if (pin != null && !pin.isEmpty()) {
            throw new IllegalArgumentException(UNAVAILABLE);
        }
        JsonNode draft;
        try {
            draft = JSON.readTree(state);
        } catch (JacksonException invalid) {
            throw new IllegalArgumentException(UNAVAILABLE);
        }
        if (!brand.equals(value(draft, "brand"))) {
            throw new IllegalArgumentException(UNAVAILABLE);
        }
        if (draft.has("command")) {
            return verify(draft, state, transport, verifier);
        }
        String device = value(draft, "device");
        boolean regional = draft.path("regional").asBoolean(false);
        int interval = interval(draft.path("interval").asInt(5));
        if (!validDevice(device) || regional && !"lark".equals(brand)) {
            throw new IllegalArgumentException(UNAVAILABLE);
        }
        long now = clock.instant().getEpochSecond();
        if (draft.path("next_poll").asLong(0) > now) {
            return waiting(Phase.WAIT_SCAN, state, null);
        }
        return pollDevice(device, regional, interval, transport);
    }

    private Status pollDevice(String device, boolean regional, int interval, Transport transport) {
        var form = Map.of("action", "poll", "device_code", device);
        var response = exchange(transport, regional ? INTERNATIONAL : DOMESTIC, form);
        JsonNode data = response.status() == 429 ? JSON.createObjectNode() : parse(response);
        String error = value(data, "error");
        if ("access_denied".equals(error) || "expired_token".equals(error) || "invalid_grant".equals(error)) {
            return waiting(Phase.EXPIRED, "", null);
        }
        String reportedBrand = value(data.path("user_info"), "tenant_brand");
        if ("lark".equals(reportedBrand) && "lark".equals(brand) && !regional) {
            return pollDevice(device, true, interval, transport);
        }
        if (!reportedBrand.isBlank() && !brand.equals(reportedBrand)) {
            return waiting(Phase.EXPIRED, "", null);
        }
        if (response.status() == 429 || "slow_down".equals(error)) {
            return delay(device, regional, interval(interval + 5));
        }
        if ("authorization_pending".equals(error)) {
            return delay(device, regional, interval);
        }
        String app = value(data, "client_id");
        String secret = value(data, "client_secret");
        if (response.status() != 200 || !error.isEmpty()) {
            throw new IllegalStateException(UNAVAILABLE);
        }
        if (app.isEmpty() && secret.isEmpty()) {
            return delay(device, regional, interval);
        }
        // The international application can only be granted by its own account endpoint.
        if ("lark".equals(brand) && !regional) {
            return waiting(Phase.EXPIRED, "", null);
        }
        String scanner = value(data.path("user_info"), "open_id");
        if (!validGrant(app, secret, scanner)) {
            throw new IllegalStateException(UNAVAILABLE);
        }
        String command = "/connect " + UUID.randomUUID().toString().replace("-", "");
        String pending = JSON.writeValueAsString(Map.of("brand", brand, "app", app, "secret", secret,
                "scanner", scanner, "command", command));
        return waiting(Phase.WAIT_MESSAGE, pending, command);
    }

    private Status verify(JsonNode draft, String state, Transport transport, ProofVerifier verifier) {
        String app = value(draft, "app");
        String secret = value(draft, "secret");
        String scanner = value(draft, "scanner");
        String command = value(draft, "command");
        if (!validGrant(app, secret, scanner) || !isInstruction(command)) {
            throw new IllegalArgumentException(UNAVAILABLE);
        }
        String tenant;
        try {
            tenant = verifier.capture(app, secret, scanner, command, transport);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(UNAVAILABLE);
        }
        if (tenant.isEmpty()) {
            return waiting(Phase.WAIT_MESSAGE, state, command);
        }
        return new Status(Phase.COMPLETE, "", app, Map.of("tenant_key", tenant), Map.of("app_secret", secret));
    }

    static String proofTenant(JsonNode event, String app, String scanner, String command) {
        JsonNode header = event.path("header");
        JsonNode payload = event.path("event");
        JsonNode sender = payload.path("sender");
        JsonNode message = payload.path("message");
        String tenant = value(header, "tenant_key");
        String senderTenant = value(sender, "tenant_key");
        if (!app.equals(value(header, "app_id")) || !"im.message.receive_v1".equals(value(header, "event_type"))
                || !EastImProtocol.id(tenant) || !senderTenant.isEmpty() && !tenant.equals(senderTenant)
                || !"user".equals(value(sender, "sender_type")) || !scanner.equals(value(sender.path("sender_id"), "open_id"))
                || !"text".equals(value(message, "message_type")) || !"p2p".equals(value(message, "chat_type"))
                || !EastImProtocol.pathId(value(message, "message_id")) || !EastImProtocol.pathId(value(message, "chat_id"))) {
            return "";
        }
        String text = value(JSON.readTree(value(message, "content")), "text").strip();
        return EastImProtocol.equalsSecret(text, command) ? tenant : "";
    }

    static boolean isInstruction(String text) {
        return INSTRUCTION.matcher(text).matches();
    }

    private Status delay(String device, boolean regional, int interval) {
        return waiting(Phase.WAIT_SCAN, scanState(device, regional, interval,
                clock.instant().plusSeconds(interval).getEpochSecond()), null);
    }

    private String scanState(String device, boolean regional, int interval, long next) {
        return JSON.writeValueAsString(Map.of("brand", brand, "device", device, "regional", regional,
                "interval", interval, "next_poll", next));
    }

    private static Status waiting(Phase phase, String state, String instruction) {
        return new Status(phase, state, null, Map.of(), Map.of(), instruction);
    }

    private String launcher(String raw, String device) {
        if (raw.isBlank() || raw.length() > 2048 || raw.contains(device)) {
            throw new IllegalStateException(UNAVAILABLE);
        }
        try {
            URI uri = URI.create(raw);
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || !LAUNCHER_HOSTS.contains(uri.getHost())
                    || uri.getPort() != -1 || uri.getUserInfo() != null || uri.getRawFragment() != null
                    || !LAUNCHER.equals(uri.getRawPath()) || uri.getRawQuery() == null) {
                throw new IllegalStateException(UNAVAILABLE);
            }
            String userCode = "";
            for (String parameter : uri.getRawQuery().split("&")) {
                String[] parts = parameter.split("=", 2);
                String key = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
                String candidate = parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
                if ("device_code".equals(key) || candidate.contains(device)) {
                    throw new IllegalStateException(UNAVAILABLE);
                }
                if ("user_code".equals(key)) {
                    if (!userCode.isEmpty() || !EastImProtocol.token(candidate)) {
                        throw new IllegalStateException(UNAVAILABLE);
                    }
                    userCode = candidate;
                }
            }
            if (userCode.isEmpty()) {
                throw new IllegalStateException(UNAVAILABLE);
            }
            Map<String, String> parameters = new LinkedHashMap<>();
            parameters.put("user_code", userCode);
            parameters.put("addons", addons());
            parameters.put("createOnly", "true");
            parameters.put("from", "sdk");
            parameters.put("tp", "sdk");
            parameters.put("source", "go-sdk/saasforge");
            return origin + LAUNCHER + "?" + encoded(parameters);
        } catch (IllegalArgumentException | IOException invalid) {
            throw new IllegalStateException(UNAVAILABLE);
        }
    }

    private static String addons() throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(raw)) {
            gzip.write(bytes(ADDONS));
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray());
    }

    private static Transport.Response exchange(Transport transport, URI target, Map<String, String> form) {
        try {
            return transport.exchange("POST", target, Map.of("Content-Type", "application/x-www-form-urlencoded"),
                    bytes(encoded(form)), Duration.ofSeconds(7));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(UNAVAILABLE);
        } catch (IOException unavailable) {
            throw new IllegalStateException(UNAVAILABLE);
        }
    }

    private static JsonNode parse(Transport.Response response) {
        if (response.status() != 200 && response.status() != 400 || response.body().length > 32 * 1024) {
            throw new IllegalStateException(UNAVAILABLE);
        }
        try {
            JsonNode result = JSON.readTree(response.body());
            if (result.isObject()) {
                return result;
            }
        } catch (JacksonException invalid) {
            throw new IllegalStateException(UNAVAILABLE);
        }
        throw new IllegalStateException(UNAVAILABLE);
    }

    private static String encoded(Map<String, String> parameters) {
        return parameters.entrySet().stream().map(field -> EastImProtocol.query(field.getKey()) + "="
                + EastImProtocol.query(field.getValue())).collect(java.util.stream.Collectors.joining("&"));
    }

    private static boolean validDevice(String device) {
        return device.length() <= 4096 && EastImProtocol.token(device);
    }

    private static boolean validGrant(String app, String secret, String scanner) {
        return APPLICATION.matcher(app).matches() && SCANNER.matcher(scanner).matches()
                && secret.length() <= 512 && !secret.startsWith("{") && EastImProtocol.token(secret);
    }

    private static int interval(int seconds) {
        return Math.clamp(seconds, 5, 900);
    }

    @FunctionalInterface
    interface ProofVerifier {
        String capture(String app, String secret, String scanner, String command, Transport transport)
                throws InterruptedException;
    }
}
