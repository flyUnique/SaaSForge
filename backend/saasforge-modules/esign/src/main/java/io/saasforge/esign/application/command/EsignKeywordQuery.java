package io.saasforge.esign.application.command;

public record EsignKeywordQuery(String fieldKey, String keyword) {

    public EsignKeywordQuery {
        fieldKey = requireText(fieldKey, "fieldKey");
        keyword = requireText(keyword, "keyword");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
