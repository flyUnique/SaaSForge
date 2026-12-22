package io.saasforge.app.im.provider.east;

import io.saasforge.app.im.provider.ImProviderAdapter.Inbound;
import io.saasforge.app.im.provider.ImProviderAdapter.Attachment;
import io.saasforge.app.im.provider.ImProviderAdapter.AttachmentData;
import io.saasforge.app.im.provider.ImProviderAdapter.InvalidAttachment;
import io.saasforge.app.im.provider.ImProviderAdapter.SendResult;
import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import io.saasforge.app.im.provider.ImProviderAttachments;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class EastImProtocol {
    static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    static final Map<String, String> JSON_HEADERS = Map.of("Content-Type", "application/json");
    static final String INVALID_TARGET = "IM_PROVIDER_TARGET_INVALID";
    static final String NO_RECEIPT = "IM_PROVIDER_NO_RECEIPT";
    static final String REJECTED = "IM_PROVIDER_REJECTED";
    static final String TOKEN_UNAVAILABLE = "IM_PROVIDER_TOKEN_UNAVAILABLE";
    private static final Duration MAX_CLOCK_SKEW = Duration.ofMinutes(5);
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_.@:=+-]{1,256}");
    private static final Pattern PATH_ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");

    private EastImProtocol() { }

    static boolean id(String value) {
        return ID.matcher(value).matches();
    }

    static boolean pathId(String value) {
        return PATH_ID.matcher(value).matches();
    }

    static boolean fresh(String value, Instant received) {
        try {
            long timestamp = Long.parseLong(value);
            Instant sent = timestamp > 100_000_000_000L
                    ? Instant.ofEpochMilli(timestamp) : Instant.ofEpochSecond(timestamp);
            return Duration.between(sent, received).abs().compareTo(MAX_CLOCK_SKEW) <= 0;
        } catch (DateTimeException | ArithmeticException | NumberFormatException invalid) {
            return false;
        }
    }

    static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    static String string(JsonNode node) {
        return node.isString() ? node.stringValue() : "";
    }

    static String value(JsonNode node, String field) {
        return node == null ? "" : string(node.path(field));
    }

    static String query(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    static String queryValue(URI uri, String key) {
        String raw = uri.getRawQuery();
        String found = null;
        if (raw != null) {
            for (String parameter : raw.split("&")) {
                String[] pair = parameter.split("=", 2);
                if (key.equals(URLDecoder.decode(pair[0], StandardCharsets.UTF_8))) {
                    if (found != null || pair.length != 2) {
                        return "";
                    }
                    found = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
                }
            }
        }
        return found == null ? "" : found;
    }

    static byte[] digest(String algorithm, byte[]... parts) throws GeneralSecurityException {
        MessageDigest digest = MessageDigest.getInstance(algorithm);
        for (byte[] part : parts) {
            digest.update(part);
        }
        return digest.digest();
    }

    static byte[] hmacSha1(String secret, String value) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(bytes(secret), "HmacSHA1"));
        return mac.doFinal(bytes(value));
    }

    static boolean equalsSecret(String actual, String expected) {
        return !expected.isBlank() && MessageDigest.isEqual(bytes(expected), bytes(actual));
    }

    static boolean equalsHex(String supplied, byte[] expected) {
        return supplied.length() == expected.length * 2
                && MessageDigest.isEqual(expected, HexFormat.of().parseHex(supplied));
    }

    static byte[] decryptCbc(byte[] key, byte[] iv, byte[] encrypted, int blockSize)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        byte[] plaintext = cipher.doFinal(encrypted);
        int padding = plaintext.length == 0 ? 0 : Byte.toUnsignedInt(plaintext[plaintext.length - 1]);
        if (padding == 0 || padding > blockSize || padding > plaintext.length) {
            throw new GeneralSecurityException("IM_PROVIDER_INVALID_PADDING");
        }
        for (int index = plaintext.length - padding; index < plaintext.length; index++) {
            if (Byte.toUnsignedInt(plaintext[index]) != padding) {
                throw new GeneralSecurityException("IM_PROVIDER_INVALID_PADDING");
            }
        }
        return Arrays.copyOf(plaintext, plaintext.length - padding);
    }

    static Inbound text(String sender, String conversation, String message, String group, String body,
            JsonNode address) {
        return incoming(sender, conversation, message, group, body, address, List.of());
    }

    static Inbound incoming(String sender, String conversation, String message, String group, String body,
            JsonNode address, List<Attachment> attachments) {
        if (!id(sender) || conversation.isBlank() || !id(message) || body.isBlank() && attachments.isEmpty()) {
            return null;
        }
        return new Inbound(sender, conversation, message, group, body.strip(), address, attachments);
    }

    static URI mediaUri(String raw, Set<String> hosts) {
        if (raw.isBlank() || raw.length() > 4096) { return null; }
        try {
            URI target = ImProviderAttachments.trustedUrl(raw, hosts::contains);
            return target.getRawPath().isBlank() ? null : target;
        } catch (InvalidAttachment invalid) {
            return null;
        }
    }

    static AttachmentData downloadMedia(URI endpoint, Map<String, String> headers, Set<String> redirectHosts,
            Attachment attachment, int maxBytes, Transport transport) throws IOException, InterruptedException {
        var response = transport.download(endpoint, headers, maxBytes);
        if (Set.of(301, 302, 303, 307, 308).contains(response.status())) {
            URI location = mediaUri(response.header("location"), redirectHosts);
            if (location == null) { throw new InvalidAttachment(); }
            response = transport.download(location, Map.of(), maxBytes);
        }
        return ImProviderAttachments.downloaded(response, attachment);
    }

    static boolean success(int status) {
        return status >= 200 && status < 300;
    }

    static boolean token(String value) {
        return !value.isBlank() && value.length() <= 4096
                && value.chars().allMatch(character -> character >= 0x21 && character <= 0x7e);
    }

    static SendResult unexpectedDeliveryStatus(int status) {
        if (status == 429) {
            return SendResult.retryable("IM_PROVIDER_RATE_LIMITED");
        }
        if (status >= 400 && status < 500 && status != 408) {
            return SendResult.rejected(REJECTED);
        }
        return SendResult.unknown(NO_RECEIPT);
    }
}
