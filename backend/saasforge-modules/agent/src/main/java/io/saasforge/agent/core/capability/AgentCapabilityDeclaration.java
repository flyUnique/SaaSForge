package io.saasforge.agent.core.capability;

import java.util.Objects;

public record AgentCapabilityDeclaration(String code, String name, AgentCapabilityKind kind, AgentCapabilitySpecification specification) {
    public AgentCapabilityDeclaration {
        if (code == null || !code.matches("[A-Za-z][A-Za-z0-9._-]{0,139}") || name == null || name.isBlank() || name.length() > 200)
            throw new IllegalArgumentException("Invalid native capability identity");
        name = name.trim(); Objects.requireNonNull(kind); Objects.requireNonNull(specification);
    }
}
