package io.saasforge.agent.core.skill;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/** Bounded, SDK-independent source data; binary contents never become prompt prose. */
public record AgentSkillContextPayload(String text, List<Attachment> attachments) {
    public static final int MAX_ATTACHMENT_BYTES = 262_144;
    public static final int MAX_ATTACHMENTS = 16;
    public static final int MAX_BINARY_BYTES = 1_048_576;

    public AgentSkillContextPayload {
        Objects.requireNonNull(text, "text");
        attachments = List.copyOf(attachments);
    }

    public enum Kind { IMAGE, AUDIO, BINARY }

    /** Construction also verifies decoded snapshots before their contents can be reused. */
    public record Attachment(String id, String mediaType, String base64, Kind kind, long sizeBytes) {
        public Attachment {
            if (id == null || kind == null || !canonicalMediaType(mediaType).equals(mediaType)) throw invalid();
            byte[] bytes = decoded(base64);
            if (bytes.length != sizeBytes || classify(mediaType, bytes) != kind
                    || !attachmentId(mediaType, bytes).equals(id)) throw invalid();
        }

        public static Attachment create(String mediaType, String base64) {
            String canonical = canonicalMediaType(mediaType);
            byte[] bytes = decoded(base64);
            return new Attachment(attachmentId(canonical, bytes), canonical, base64,
                    classify(canonical, bytes), bytes.length);
        }

        /** Type and parameter names are case-insensitive; opaque parameter values keep their case. */
        public static String canonicalMediaType(String value) {
            return new MediaTypeParser(value).parse();
        }

        @Override
        public String toString() {
            return "Attachment[id=" + id + ", mediaType=" + mediaType + ", kind=" + kind
                    + ", sizeBytes=" + sizeBytes + "]";
        }
    }

    private static final int MAX_ENCODED_BYTES = ((MAX_ATTACHMENT_BYTES + 2) / 3) * 4;
    private static final Set<String> IMAGE_TYPES = Set.of("image/png", "image/jpeg", "image/webp", "image/gif");
    private static final Set<String> AUDIO_TYPES = Set.of("audio/wav", "audio/mpeg");
    private static final Map<String, String> MIME_ALIASES = Map.of(
            "audio/mp3", "audio/mpeg", "audio/x-mp3", "audio/mpeg", "audio/x-mpeg", "audio/mpeg",
            "audio/x-wav", "audio/wav", "audio/wave", "audio/wav", "audio/vnd.wave", "audio/wav");

    private static byte[] decoded(String base64) {
        if (base64 == null) throw invalid();
        if (base64.length() > MAX_ENCODED_BYTES) throw tooLarge();
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
        if (bytes.length > MAX_ATTACHMENT_BYTES) throw tooLarge();
        if (!Base64.getEncoder().encodeToString(bytes).equals(base64)) throw invalid();
        return bytes;
    }

    private static Kind classify(String mediaType, byte[] bytes) {
        String type = mediaType.split(";", 2)[0];
        if (IMAGE_TYPES.contains(type) || AUDIO_TYPES.contains(type)) {
            boolean valid = switch (type) {
                case "image/png" -> prefix(bytes, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a);
                case "image/jpeg" -> bytes.length >= 4 && prefix(bytes, 0xff, 0xd8, 0xff);
                case "image/gif" -> ascii(bytes, 0, "GIF87a") || ascii(bytes, 0, "GIF89a");
                case "image/webp" -> ascii(bytes, 0, "RIFF") && ascii(bytes, 8, "WEBP");
                case "audio/wav" -> ascii(bytes, 0, "RIFF") && ascii(bytes, 8, "WAVE");
                case "audio/mpeg" -> mp3Header(bytes);
                default -> false;
            };
            if (!valid) throw invalid();
            return IMAGE_TYPES.contains(type) ? Kind.IMAGE : Kind.AUDIO;
        }
        return Kind.BINARY;
    }

    private static boolean mp3Header(byte[] bytes) {
        if (ascii(bytes, 0, "ID3")) {
            if (bytes.length < 10 || bytes[3] < 2 || bytes[3] > 4 || (bytes[4] & 0xff) == 0xff) return false;
            for (int index = 6; index < 10; index++) if ((bytes[index] & 0x80) != 0) return false;
            return true;
        }
        if (bytes.length < 4) return false;
        int second = bytes[1] & 0xff;
        int third = bytes[2] & 0xff;
        return (bytes[0] & 0xff) == 0xff && (second & 0xe0) == 0xe0
                && (second & 0x18) != 0x08 && (second & 0x06) == 0x02
                && (third & 0xf0) != 0 && (third & 0xf0) != 0xf0 && (third & 0x0c) != 0x0c;
    }

    private static boolean ascii(byte[] bytes, int offset, String signature) {
        if (bytes.length < offset + signature.length()) return false;
        for (int index = 0; index < signature.length(); index++) {
            if ((bytes[offset + index] & 0xff) != signature.charAt(index)) return false;
        }
        return true;
    }

    private static boolean prefix(byte[] bytes, int... signature) {
        if (bytes.length < signature.length) return false;
        for (int index = 0; index < signature.length; index++) {
            if ((bytes[index] & 0xff) != signature[index]) return false;
        }
        return true;
    }

    private static String attachmentId(String mediaType, byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(mediaType.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) '\n');
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw invalid();
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("AGENT_SKILL_CONTEXT_INVALID");
    }

    private static IllegalArgumentException tooLarge() {
        return new IllegalArgumentException("AGENT_SKILL_CONTEXT_TOO_LARGE");
    }

    /** RFC MIME tokens and quoted parameters, bounded before parsing. No wildcard media ranges. */
    private static final class MediaTypeParser {
        private final String value;
        private int offset;

        private MediaTypeParser(String value) {
            if (value == null || value.isBlank() || value.length() > 256 || !value.equals(value.trim())
                    || value.chars().anyMatch(character -> Character.isISOControl(character) || character > 127)) {
                throw invalid();
            }
            this.value = value;
        }

        private String parse() {
            String type = token().toLowerCase(Locale.ROOT);
            require('/');
            String subtype = token().toLowerCase(Locale.ROOT);
            if (type.contains("*") || subtype.contains("*")) throw invalid();
            String baseType = type + "/" + subtype;
            StringBuilder canonical = new StringBuilder(MIME_ALIASES.getOrDefault(baseType, baseType));
            Map<String, String> parameters = new TreeMap<>();
            while (offset < value.length()) {
                spaces();
                require(';');
                spaces();
                String name = token().toLowerCase(Locale.ROOT);
                spaces();
                require('=');
                spaces();
                String parameter = offset < value.length() && value.charAt(offset) == '"' ? quoted() : token();
                if ("charset".equals(name)) parameter = parameter.toLowerCase(Locale.ROOT);
                if (parameters.putIfAbsent(name, parameter) != null) throw invalid();
            }
            parameters.forEach((name, parameter) -> canonical.append(';').append(name).append('=').append(parameter));
            return canonical.toString();
        }

        private String token() {
            int start = offset;
            while (offset < value.length()) {
                char character = value.charAt(offset);
                if (character <= 32 || "()<>@,;:\\\"/[]?=".indexOf(character) >= 0) break;
                offset++;
            }
            if (start == offset) throw invalid();
            return value.substring(start, offset);
        }

        private String quoted() {
            int start = offset++;
            while (offset < value.length()) {
                char character = value.charAt(offset++);
                if (character == '"') return value.substring(start, offset);
                if (character == '\\') {
                    if (offset == value.length()) throw invalid();
                    offset++;
                }
            }
            throw invalid();
        }

        private void spaces() {
            while (offset < value.length() && value.charAt(offset) == ' ') offset++;
        }

        private void require(char character) {
            if (offset == value.length() || value.charAt(offset++) != character) throw invalid();
        }
    }
}
