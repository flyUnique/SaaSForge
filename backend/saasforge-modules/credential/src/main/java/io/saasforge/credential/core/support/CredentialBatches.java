package io.saasforge.credential.core.support;

import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.BiFunction;
import java.util.function.ToLongFunction;

/** Keyset traversal keeps retained history out of memory and visits each live row at most once. */
public final class CredentialBatches {
    public static final int SIZE = 200;
    private CredentialBatches() { }
    public static <T> Iterable<T> scan(BiFunction<Long, Integer, List<T>> load, ToLongFunction<T> id) {
        return () -> new Iterator<>() {
            private List<T> page = List.of();
            private int position;
            private long after;
            private boolean done;
            @Override public boolean hasNext() {
                if (position == page.size() && !done) {
                    page = load.apply(after, SIZE);
                    position = 0;
                    done = page.isEmpty();
                }
                return !done;
            }
            @Override public T next() {
                if (!hasNext()) throw new NoSuchElementException();
                T value = page.get(position++);
                long next = id.applyAsLong(value);
                if (next <= after) throw new IllegalStateException("CREDENTIAL_CURSOR_NOT_INCREASING");
                after = next;
                return value;
            }
        };
    }
    public static int limit(int value) {
        if (value < 1 || value > SIZE) throw new IllegalArgumentException("CREDENTIAL_PAGE_LIMIT_INVALID");
        return value;
    }
}
