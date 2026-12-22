package io.saasforge.cache.adapter.metadata;

import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;

/** An owning adapter explicitly permits one immutable text/JSON column. */
public record MetadataBodyField<E>(String column, Function<E, String> read, BiConsumer<E, String> write) {
    public MetadataBodyField {
        if (column == null || !column.matches("[a-z][a-z0-9_]*")) throw new IllegalArgumentException("Invalid body column");
        Objects.requireNonNull(read, "read"); Objects.requireNonNull(write, "write");
    }
}
