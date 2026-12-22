package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

public record ExpectedCapabilityBinding(
        String family,
        int bindingVersion,
        Long appId,
        Long tenantId,
        Long capabilityId,
        Long capabilityVersionId,
        String capabilityCode,
        int capabilityVersion,
        String contentHash
) {
    public static final String AGENT_CAPABILITY_FAMILY = "AGENT_CAPABILITY";
    public static final int AGENT_CAPABILITY_BINDING_VERSION = 1;

    public ExpectedCapabilityBinding {
        if (!AGENT_CAPABILITY_FAMILY.equals(family)) {
            throw new IllegalArgumentException("family must be AGENT_CAPABILITY");
        }
        if (bindingVersion != AGENT_CAPABILITY_BINDING_VERSION) {
            throw new IllegalArgumentException("bindingVersion must be 1");
        }
        appId = AgentContracts.requirePositiveId(appId, "appId");
        if (tenantId != null) {
            tenantId = AgentContracts.requirePositiveId(tenantId, "tenantId");
        }
        capabilityId = AgentContracts.requirePositiveId(capabilityId, "capabilityId");
        capabilityVersionId = AgentContracts.requirePositiveId(capabilityVersionId, "capabilityVersionId");
        AgentCapabilityRef ref = AgentCapabilityRef.of(capabilityCode, capabilityVersion);
        if (!Objects.equals(capabilityCode, ref.capabilityCode())) {
            throw new IllegalArgumentException("capabilityCode must be exact");
        }
        capabilityCode = ref.capabilityCode();
        capabilityVersion = ref.capabilityVersion();
        String validatedHash = AgentContracts.requireLowercaseHex64(contentHash, "contentHash");
        if (!Objects.equals(contentHash, validatedHash)) {
            throw new IllegalArgumentException("contentHash must be exact");
        }
        contentHash = validatedHash;
    }
}
