package io.saasforge.agent.core.definition;

import io.saasforge.agent.core.support.AgentContracts;

/** Parent author presentation is independent of whether any version was published. */
public record AgentAuthorPresentation(String name, String description) {
    public AgentAuthorPresentation {
        name = AgentContracts.requireNonBlank(name, "name");
        description = description == null ? null : description.trim();
    }
}
