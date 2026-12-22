package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;

import java.util.Objects;
import java.util.Set;

/**
 * The workspace artifact roles a processor consumes and may create.
 */
public record FileParseArtifactContract(
        Set<FileParseArtifactRole> inputArtifactRoles,
        Set<FileParseArtifactRole> outputArtifactRoles
) {

    public FileParseArtifactContract {
        inputArtifactRoles = immutableRoles(inputArtifactRoles, "inputArtifactRoles");
        outputArtifactRoles = immutableRoles(outputArtifactRoles, "outputArtifactRoles");
    }

    private static Set<FileParseArtifactRole> immutableRoles(Set<FileParseArtifactRole> roles, String name) {
        if (roles != null && roles.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException(name + " must not contain null");
        }
        return roles == null ? Set.of() : Set.copyOf(roles);
    }
}
