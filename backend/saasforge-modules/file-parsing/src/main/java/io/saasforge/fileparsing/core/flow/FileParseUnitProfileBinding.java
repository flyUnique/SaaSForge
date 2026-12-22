package io.saasforge.fileparsing.core.flow;

import java.util.Objects;

/** Frozen relational business binding; intentionally excludes execution plans and result payloads. */
public record FileParseUnitProfileBinding(FileParseExecutionScope scope, Long groupId,
        Long profileVersionId, String businessHandlerCode) {
    public FileParseUnitProfileBinding {
        Objects.requireNonNull(scope, "scope must not be null");
        if (groupId == null || groupId < 1 || profileVersionId == null || profileVersionId < 1) {
            throw new IllegalArgumentException("unit binding requires positive group and Profile identities");
        }
        if (businessHandlerCode == null || businessHandlerCode.isBlank()
                || !businessHandlerCode.equals(businessHandlerCode.trim())) {
            throw new IllegalArgumentException("unit binding requires an explicit business Handler");
        }
    }
}
