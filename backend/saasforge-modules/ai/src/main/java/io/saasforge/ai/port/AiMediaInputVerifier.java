package io.saasforge.ai.port;

import io.saasforge.security.SecurityContext;
import java.net.URI;

/** Owned by AI; implementations verify the scoped durable source and its exact authorized transport binding. */
@FunctionalInterface
public interface AiMediaInputVerifier {
    AiVerifiedMediaIdentity verify(SecurityContext context, Long mediaId, URI transportUri);
}
