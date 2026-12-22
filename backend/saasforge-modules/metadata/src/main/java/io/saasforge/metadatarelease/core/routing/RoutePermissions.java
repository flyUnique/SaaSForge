package io.saasforge.metadatarelease.core.routing;

/** Stable capability permissions; individual resources perform independent native authorization. */
public final class RoutePermissions {
    private RoutePermissions() { }
    public static final String READ = "metadata:version-route:read";
    public static final String WRITE = "metadata:version-route:write";
    public static final String ACTIVATE = "metadata:version-route:activate";
    public static final String PAUSE = "metadata:version-route:pause";
    public static final String ROLLBACK = "metadata:version-route:rollback";
}
