package io.saasforge.sandbox.port;

public final class SandboxConfigurationConflictException extends RuntimeException {

    public SandboxConfigurationConflictException(String resourceType, String code, int version) {
        super("sandbox " + resourceType + " config " + code + "@" + version + " has been modified");
    }
}
