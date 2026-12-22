package io.saasforge.notification.adapter.channel.dingtalk;

import io.saasforge.common.http.BoundedDnsLookup;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.common.http.PublicNetworkAddress;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Validates the provider's public target. Secret query fields are accepted only by offline extraction. */
public final class DingTalkRobotTarget {
    private static final String HOST = "oapi.dingtalk.com";
    private static final String PATH = "/robot/send";
    private static final Set<String> SECRET_PARAMETERS = Set.of("accesstoken", "token", "sign", "signature",
            "signingsecret", "signingkey", "timestamp", "authorization", "apikey", "secret", "clientsecret",
            "webhook", "webhookurl", "password");

    private DingTalkRobotTarget() { }

    @FunctionalInterface
    public interface DnsLookup {
        List<InetAddress> resolve(String host, Duration timeout) throws Exception;
    }

    public static List<InetAddress> publicAddresses(String host, Duration timeout) throws Exception {
        return publicAddresses(host, timeout, BoundedDnsLookup::resolve);
    }

    public static List<InetAddress> publicAddresses(String host, Duration timeout, DnsLookup dns) throws Exception {
        var resolved = dns.resolve(host, timeout);
        if (resolved.isEmpty() || resolved.stream().anyMatch(address -> !PublicNetworkAddress.isPublicAddress(address))) {
            throw new UnknownHostException("DINGTALK_ROBOT_ADDRESS_DENIED");
        }
        return List.copyOf(resolved);
    }

    public static URI publicEndpoint(String value) {
        return parse(value, false).endpoint();
    }

    public static boolean standard(URI uri) {
        return HOST.equalsIgnoreCase(uri.getHost()) && PATH.equals(uri.getRawPath())
                && (uri.getPort() == -1 || uri.getPort() == 443);
    }

    public static LegacyTarget legacyEndpoint(String value) {
        return parse(value, true);
    }

    public static boolean secretField(String key) {
        String normalized = key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return SECRET_PARAMETERS.contains(normalized);
    }

    public record LegacyTarget(URI endpoint, String accessToken) {
        @Override public String toString() { return "DingTalkLegacyTarget[REDACTED]"; }
    }

    private static LegacyTarget parse(String value, boolean legacy) {
        try {
            if (value == null || value.length() > 2048 || !value.equals(value.trim())) throw invalid();
            URI uri = URI.create(value);
            HttpsOrigins.canonical(uri);
            if (uri.getRawPath().startsWith("//") || !uri.normalize().getRawPath().equals(uri.getRawPath())
                    || uri.getPath().chars().anyMatch(Character::isISOControl)) throw invalid();
            String token = null;
            var parameters = new ArrayList<String>();
            var names = new HashSet<String>();
            if (uri.getRawQuery() != null) {
                for (String parameter : uri.getRawQuery().split("&", -1)) {
                    String[] fields = parameter.split("=", 2);
                    if (fields.length != 2) throw invalid();
                    String name = decode(fields[0]);
                    String content = decode(fields[1]);
                    if (!name.matches("[A-Za-z0-9_.-]{1,64}") || !names.add(name.toLowerCase(Locale.ROOT))
                            || content.chars().anyMatch(character -> Character.isISOControl(character)
                                    || character == '&' || character == ';' || character == '%' || character == '#')) throw invalid();
                    if (legacy && "access_token".equals(fields[0])) {
                        if (content.isBlank() || content.length() > 1024) throw invalid();
                        token = content;
                    } else {
                        if (secretField(name)) throw invalid();
                        parameters.add(parameter);
                    }
                }
            }
            if (legacy && token == null) throw invalid();
            return new LegacyTarget(URI.create("https://" + uri.getRawAuthority().toLowerCase(Locale.ROOT) + uri.getRawPath()
                    + (parameters.isEmpty() ? "" : "?" + String.join("&", parameters))), token);
        } catch (IllegalArgumentException rejected) {
            throw invalid();
        }
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("DINGTALK_ROBOT_TARGET_INVALID");
    }
}
