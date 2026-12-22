package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.port.FileParseInputAdapter;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class FileParseInputAdapterRegistry {

    private final Map<String, FileParseInputAdapter> adaptersByContentType;

    public FileParseInputAdapterRegistry(Collection<FileParseInputAdapter> adapters) {
        Map<String, FileParseInputAdapter> indexed = new LinkedHashMap<>();
        if (adapters != null) {
            for (FileParseInputAdapter adapter : adapters) {
                Objects.requireNonNull(adapter, "input adapter must not be null");
                requireCode(adapter.adapterCode(), "input adapter code must be non-blank and trimmed");
                Set<String> contentTypes = adapter.supportedContentTypes();
                if (contentTypes == null || contentTypes.isEmpty()) {
                    throw new IllegalArgumentException("input adapter supported content types must not be empty");
                }
                for (String contentType : contentTypes) {
                    String canonicalContentType = canonicalContentType(contentType);
                    if (indexed.putIfAbsent(canonicalContentType, adapter) != null) {
                        throw new IllegalArgumentException("duplicate input adapter MIME: " + canonicalContentType);
                    }
                }
            }
        }
        this.adaptersByContentType = Map.copyOf(indexed);
    }

    public List<String> listContentTypes() {
        List<String> contentTypes = new ArrayList<>(adaptersByContentType.keySet());
        contentTypes.sort(Comparator.naturalOrder());
        return List.copyOf(contentTypes);
    }

    public Optional<FileParseInputAdapter> find(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(adaptersByContentType.get(canonicalContentType(contentType)));
    }

    public FileParseInputAdapter require(String contentType) {
        return find(contentType)
                .orElseThrow(() -> new IllegalArgumentException("file parse input adapter unavailable: " + contentType));
    }

    private static String canonicalContentType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            throw new IllegalArgumentException("contentType must not be blank");
        }
        String canonical = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (canonical.isBlank()) {
            throw new IllegalArgumentException("contentType must not be blank");
        }
        return canonical;
    }

    private static String requireCode(String value, String message) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(message);
        }
        return value;
    }
}
