package io.saasforge.ocr.adapter.provider;

import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrRecognitionType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Adds common document names while preserving provider fields and previously supported aliases. */
public final class OcrDocumentFields {

    private OcrDocumentFields() { }

    public static List<OcrField> normalize(OcrRecognitionType type, List<OcrField> original) {
        List<OcrField> result = new ArrayList<>(original);
        Map<String, OcrField> byKey = new LinkedHashMap<>();
        original.forEach(field -> byKey.putIfAbsent(field.key(), field));
        for (Alias alias : aliasesFor(type)) {
            aliases(result, byKey, alias.canonical(), alias.alias());
        }
        return List.copyOf(result);
    }

    public record Alias(String canonical, String alias) { }

    public static List<Alias> aliasesFor(OcrRecognitionType type) {
        return switch (type) {
            case ID_CARD -> List.of(new Alias("birthDate", "dateOfBirth"),
                    new Alias("issueAuthority", "issuingAuthority"), new Alias("validPeriod", "validDate"));
            case PASSPORT -> List.of(new Alias("birthDate", "dateOfBirth"),
                    new Alias("validToDate", "dateOfExpiration"), new Alias("passportType", "documentType"));
            default -> List.of();
        };
    }

    private static void aliases(List<OcrField> fields, Map<String, OcrField> byKey, String canonical, String alias) {
        copyMissing(fields, byKey, canonical, alias);
        copyMissing(fields, byKey, alias, canonical);
    }

    private static void copyMissing(List<OcrField> fields, Map<String, OcrField> byKey, String source, String target) {
        OcrField value = byKey.get(source);
        if (value != null && !byKey.containsKey(target)) {
            OcrField copied = new OcrField(target, value.value(), value.confidence());
            fields.add(copied);
            byKey.put(target, copied);
        }
    }
}
