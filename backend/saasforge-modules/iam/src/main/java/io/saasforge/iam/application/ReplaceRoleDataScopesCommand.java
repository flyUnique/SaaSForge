package io.saasforge.iam.application;

import java.util.List;
import java.util.Objects;

public record ReplaceRoleDataScopesCommand(
        Long tenantId,
        Long roleId,
        List<Long> dataScopeIds,
        List<Long> expectedDataScopeIds
) {
    public ReplaceRoleDataScopesCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(roleId, "roleId must not be null");
        dataScopeIds = List.copyOf(Objects.requireNonNull(dataScopeIds, "dataScopeIds must not be null"));
        expectedDataScopeIds = List.copyOf(Objects.requireNonNull(
                expectedDataScopeIds, "expectedDataScopeIds must not be null"));
    }
}
