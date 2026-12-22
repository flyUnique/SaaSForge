package io.saasforge.fileparsing.adapter.capability;

import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Bounded UTF-8 native decoding. CSV values deliberately remain strings. */
public final class FileParseNativeContent {
    public static final Set<String> CONTENT_TYPES = Set.of("text/plain", "application/json", "text/csv");
    public static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final int MAX_ROWS = 10_000;
    private static final int MAX_COLUMNS = 256;
    private static final JsonMapper MAPPER = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(64)
                            .maxStringLength(MAX_BYTES).maxNumberLength(1000).build())
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    private FileParseNativeContent() { }

    public static String canonicalType(String type) {
        return type == null ? "" : type.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
    }

    public static String text(byte[] bytes) {
        if (bytes == null || bytes.length > MAX_BYTES) {
            throw rejected("native input byte limit exceeded");
        }
        try {
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            if (text.startsWith("\ufeff")) text = text.substring(1);
            if (text.indexOf('\0') >= 0) throw rejected("native input contains binary null characters");
            return text;
        } catch (CharacterCodingException invalid) {
            throw rejected("native input must use valid UTF-8");
        }
    }

    public static ObjectNode candidate(String contentType, byte[] bytes) {
        String type = canonicalType(contentType);
        if (!CONTENT_TYPES.contains(type)) throw rejected("native content type is unsupported");
        String text = text(bytes);
        ObjectNode candidate = MAPPER.createObjectNode();
        candidate.put("text", text);
        candidate.putObject("fields");
        candidate.putArray("tables");
        if ("application/json".equals(type)) {
            try {
                JsonNode value = MAPPER.readTree(text);
                if (value == null || (!value.isObject() && !value.isArray())) throw rejected("JSON input must be an object or array");
                // Reuse the shared exact-number expansion budget before native values enter downstream canonical digests.
                io.saasforge.common.json.JsonContractSupport.canonicalJson(value);
                if (value.isObject()) candidate.set("fields", value);
                else candidate.set("items", value);
            } catch (FileParseInputRejectedException invalid) {
                throw invalid;
            } catch (RuntimeException invalid) {
                throw rejected("native JSON is invalid or exceeds limits");
            }
        } else if ("text/csv".equals(type)) {
            List<List<String>> rows = csv(text);
            if (rows.isEmpty()) throw rejected("CSV requires a header row");
            List<String> headers = rows.removeFirst();
            if (headers.stream().anyMatch(String::isBlank) || new HashSet<>(headers).size() != headers.size()) {
                throw rejected("CSV headers must be unique and nonblank");
            }
            if (rows.stream().anyMatch(row -> row.size() != headers.size())) throw rejected("CSV row width differs from header");
            ObjectNode table = MAPPER.createObjectNode();
            table.set("headers", MAPPER.valueToTree(headers));
            table.set("rows", MAPPER.valueToTree(rows));
            candidate.withArray("tables").add(table);
        }
        return candidate;
    }

    private static List<List<String>> csv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder value = new StringBuilder();
        boolean quoted = false;
        boolean closedQuote = false;
        boolean cellStarted = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') { value.append('"'); i++; }
                    else { quoted = false; closedQuote = true; }
                } else value.append(ch);
                continue;
            }
            if (ch == '"') {
                if (cellStarted || closedQuote) throw rejected("CSV quote is misplaced");
                quoted = true;
                cellStarted = true;
            } else if (ch == ',' || ch == '\r' || ch == '\n') {
                row.add(value.toString());
                if (row.size() > MAX_COLUMNS) throw rejected("CSV column limit exceeded");
                value.setLength(0); cellStarted = false; closedQuote = false;
                if (ch != ',') {
                    if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                    rows.add(List.copyOf(row)); row.clear();
                    if (rows.size() > MAX_ROWS + 1) throw rejected("CSV row limit exceeded");
                }
            } else {
                if (closedQuote) throw rejected("CSV has characters after a quoted cell");
                value.append(ch); cellStarted = true;
            }
        }
        if (quoted) throw rejected("CSV quote is unterminated");
        if (cellStarted || closedQuote || !row.isEmpty()) {
            row.add(value.toString());
            if (row.size() > MAX_COLUMNS || rows.size() >= MAX_ROWS + 1) throw rejected("CSV size limit exceeded");
            rows.add(List.copyOf(row));
        }
        return rows;
    }

    private static FileParseInputRejectedException rejected(String message) {
        return new FileParseInputRejectedException("FILE_PARSE_NATIVE_INVALID", message);
    }
}
