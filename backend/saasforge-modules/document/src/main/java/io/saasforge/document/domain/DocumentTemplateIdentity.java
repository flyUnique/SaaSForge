package io.saasforge.document.domain;

import io.saasforge.common.json.JsonValues;

/** Both parts of the native unique key are retained; neither is a revision ID or an App identifier. */
public record DocumentTemplateIdentity(String templateCode, String templateVersion) {
    public DocumentTemplateIdentity {
        templateCode = text(templateCode, "templateCode", 64);
        templateVersion = text(templateVersion, "templateVersion", 64);
    }

    /** Length framing is unambiguous even when a native code/version contains a separator or space. */
    public String resourceCode() {
        String encoded = templateCode.length() + ":" + templateCode + templateVersion.length() + ":" + templateVersion + ";";
        if (encoded.length() > 256) throw new IllegalArgumentException("Document identity exceeds the resource key budget");
        return encoded;
    }

    public static DocumentTemplateIdentity parseResourceCode(String encoded) {
        if (encoded == null || encoded.length() > 256) throw new IllegalArgumentException("Invalid document resource key");
        var code = part(encoded, 0);
        var version = part(encoded, code.next());
        if (version.next() != encoded.length() - 1 || encoded.charAt(version.next()) != ';')
            throw new IllegalArgumentException("Invalid document resource key");
        var identity = new DocumentTemplateIdentity(code.value(), version.value());
        if (!identity.resourceCode().equals(encoded)) throw new IllegalArgumentException("Noncanonical document resource key");
        return identity;
    }

    private static Part part(String encoded, int start) {
        int colon = encoded.indexOf(':', start);
        if (colon < 0) throw new IllegalArgumentException("Invalid document resource key");
        String digits = encoded.substring(start, colon);
        if (!digits.matches("[1-9][0-9]{0,2}")) throw new IllegalArgumentException("Invalid document resource key length");
        int length = Integer.parseInt(digits);
        int end = colon + 1 + length;
        if (length > 128 || end > encoded.length()) throw new IllegalArgumentException("Invalid document resource key length");
        return new Part(encoded.substring(colon + 1, end), end);
    }

    static String text(String value, String field, int maximum) {
        if (value == null || value.isBlank() || value.codePointCount(0, value.length()) > maximum
                || value.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Invalid document " + field);
        return JsonValues.requireValidUtf16(value, field);
    }
    private record Part(String value, int next) { }
}
