package io.saasforge.ai.port;

import java.net.URI;
import java.util.Objects;

public record AiContentPart(
        AiContentPartType type,
        String text,
        URI url,
        String filename,
        String contentType
) {

    public AiContentPart {
        type = Objects.requireNonNull(type, "type must not be null");
        switch (type) {
            case TEXT -> {
                text = Objects.requireNonNull(text, "text must not be null");
                url = null;
                filename = null;
                contentType = null;
            }
            case IMAGE_URL -> {
                text = null;
                url = requireUri(url);
                filename = null;
                contentType = null;
            }
            case FILE_URL -> {
                text = null;
                url = requireUri(url);
                filename = requireText(filename, "filename");
                contentType = requireText(contentType, "contentType");
            }
        }
    }

    public static AiContentPart text(String text) {
        return new AiContentPart(AiContentPartType.TEXT, text, null, null, null);
    }

    public static AiContentPart imageUrl(URI url) {
        return new AiContentPart(AiContentPartType.IMAGE_URL, null, url, null, null);
    }

    public static AiContentPart fileUrl(URI url, String filename, String contentType) {
        return new AiContentPart(AiContentPartType.FILE_URL, null, url, filename, contentType);
    }

    private static URI requireUri(URI value) {
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException("url must not be blank");
        }
        return value;
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
