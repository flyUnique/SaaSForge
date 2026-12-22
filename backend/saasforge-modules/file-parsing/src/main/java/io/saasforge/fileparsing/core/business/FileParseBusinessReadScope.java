package io.saasforge.fileparsing.core.business;

import java.util.Set;

public record FileParseBusinessReadScope(
        boolean global,
        Set<String> allowedBizIds
) {

    public FileParseBusinessReadScope {
        allowedBizIds = allowedBizIds == null ? Set.of() : Set.copyOf(allowedBizIds);
    }

    public static FileParseBusinessReadScope all() {
        return new FileParseBusinessReadScope(true, Set.of());
    }

    public static FileParseBusinessReadScope none() {
        return new FileParseBusinessReadScope(false, Set.of());
    }

    public static FileParseBusinessReadScope only(Set<String> allowedBizIds) {
        return new FileParseBusinessReadScope(false, allowedBizIds);
    }
}
