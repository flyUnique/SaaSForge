package io.saasforge.metadatarelease.port.routing;
import io.saasforge.metadatarelease.core.routing.RouteModels.State;
import io.saasforge.security.SecurityContext;
/** Called inside the policy transaction, so an activated strategy and its health job commit together. */
@FunctionalInterface
public interface RouteLifecycle { void activated(SecurityContext context,State state); }
