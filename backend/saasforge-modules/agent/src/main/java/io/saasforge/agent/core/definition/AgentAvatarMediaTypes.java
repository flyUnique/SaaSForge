package io.saasforge.agent.core.definition;

import java.util.Set;

/** Raster formats admitted by the native avatar, export and target installation contracts. */
public final class AgentAvatarMediaTypes {
    public static final int MAXIMUM_BYTES = 5 * 1024 * 1024;
    public static final Set<String> ALLOWED = Set.of("image/png", "image/jpeg", "image/webp");

    private AgentAvatarMediaTypes() { }

    public static void requireSupported(String contentType, Long sizeBytes) {
        if (!supports(contentType) || sizeBytes == null || sizeBytes <= 0 || sizeBytes > MAXIMUM_BYTES)
            throw new IllegalArgumentException("AGENT_AVATAR_RESOURCE_INVALID");
    }

    public static boolean supports(String contentType) {
        return ALLOWED.contains(contentType);
    }
}
