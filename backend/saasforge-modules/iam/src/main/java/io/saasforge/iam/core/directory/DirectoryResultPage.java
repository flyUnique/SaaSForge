package io.saasforge.iam.core.directory;
import java.util.List;
public record DirectoryResultPage<T>(List<T> items, long total) {
    public DirectoryResultPage { items = List.copyOf(items); if (total < 0) { throw new IllegalArgumentException("total"); } }
}
