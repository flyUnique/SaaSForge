package io.saasforge.fileparsing.core.business;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class FileParseBusinessHandlerRegistry {

    private final Map<String, FileParseBusinessHandler> handlers;

    public FileParseBusinessHandlerRegistry(Collection<FileParseBusinessHandler> handlers) {
        Map<String, FileParseBusinessHandler> indexed = new LinkedHashMap<>();
        if (handlers != null) {
            for (FileParseBusinessHandler handler : handlers) {
                Objects.requireNonNull(handler, "business handler must not be null");
                String code = requireCode(handler.handlerCode(), "business handler code must be non-blank and trimmed");
                if (indexed.putIfAbsent(code, handler) != null) {
                    throw new IllegalArgumentException("duplicate business handler: " + code);
                }
            }
        }
        this.handlers = Map.copyOf(indexed);
    }

    public List<FileParseBusinessHandler> list() {
        return List.copyOf(handlers.values());
    }

    public Optional<FileParseBusinessHandler> find(String handlerCode) {
        if (handlerCode == null || handlerCode.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(handlers.get(handlerCode));
    }

    public FileParseBusinessHandler require(String handlerCode) {
        return find(handlerCode)
                .orElseThrow(() -> new IllegalArgumentException("file parse business handler unavailable: " + handlerCode));
    }

    private static String requireCode(String value, String message) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(message);
        }
        return value;
    }
}
