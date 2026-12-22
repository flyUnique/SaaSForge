package io.saasforge.fileparsing.core.toolflow.tool;

import io.saasforge.fileparsing.port.toolflow.FileParseTool;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class FileParseToolRegistry {
    private final Map<Key, FileParseTool> tools;
    public FileParseToolRegistry(Collection<FileParseTool> registrations) {
        Map<Key, FileParseTool> found = new LinkedHashMap<>();
        for (FileParseTool tool : Objects.requireNonNull(registrations)) {
            var descriptor = Objects.requireNonNull(tool.descriptor());
            if (found.putIfAbsent(new Key(descriptor.code(), descriptor.version()), tool) != null)
                throw new IllegalArgumentException("duplicate tool code and version");
        }
        tools = Map.copyOf(found);
    }
    public FileParseTool require(String code, String version) {
        var tool = tools.get(new Key(code, version));
        if (tool == null) throw new IllegalArgumentException("exact tool version is unavailable");
        return tool;
    }
    public List<FileParseTool> list() {
        return tools.values().stream().sorted(Comparator.comparing((FileParseTool t) -> t.descriptor().code())
                .thenComparing(t -> t.descriptor().version())).toList();
    }
    private record Key(String code, String version) { }
}
