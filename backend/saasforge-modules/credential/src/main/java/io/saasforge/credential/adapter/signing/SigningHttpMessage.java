package io.saasforge.credential.adapter.signing;

import io.saasforge.common.http.HttpsOrigins;
import java.net.URI;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;

/** Exact final outbound message; this mechanism never resolves, rewrites or sends its target. */
public record SigningHttpMessage(URI uri, String method, Map<String,String> headers, byte[] body) {
    public SigningHttpMessage {
        try {
            HttpsOrigins.canonical(uri);
            if (method == null || !method.matches("[A-Z]{1,32}") || headers == null || body == null || body.length > 2 * 1024 * 1024 || "GET".equals(method) && body.length > 0) throw invalid();
            var names = new HashSet<String>();
            for (var entry : headers.entrySet()) {
                if (!entry.getKey().matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+") || !names.add(entry.getKey().toLowerCase(Locale.ROOT))
                        || entry.getValue() == null || entry.getValue().length() > 65536
                        || entry.getValue().chars().anyMatch(c -> c < 32 && c != 9 || c == 127)) throw invalid();
            }
            headers = Map.copyOf(headers); body = body.clone();
        } catch (RuntimeException rejected) { throw invalid(); }
    }
    @Override public byte[] body() { return body.clone(); }
    @Override public String toString() { return "SigningHttpMessage[REDACTED]"; }
    static IllegalArgumentException invalid() { return new IllegalArgumentException("SIGNING_MESSAGE_INVALID"); }
}
