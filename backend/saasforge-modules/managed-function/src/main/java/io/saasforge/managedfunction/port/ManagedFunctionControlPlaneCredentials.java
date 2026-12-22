package io.saasforge.managedfunction.port;

import java.util.Arrays;

public final class ManagedFunctionControlPlaneCredentials implements AutoCloseable {

    private final String accountId;
    private final char[] accessKeyId;
    private final char[] accessKeySecret;
    private final char[] securityToken;
    private boolean closed;

    public ManagedFunctionControlPlaneCredentials(
            String accountId,
            char[] accessKeyId,
            char[] accessKeySecret,
            char[] securityToken
    ) {
        if (accountId == null || accountId.isBlank() || !accountId.equals(accountId.trim())) {
            throw new IllegalArgumentException("accountId is required and must not be padded");
        }
        this.accountId = accountId;
        this.accessKeyId = requiredCopy(accessKeyId, "accessKeyId");
        this.accessKeySecret = requiredCopy(accessKeySecret, "accessKeySecret");
        this.securityToken = optionalCopy(securityToken);
    }

    public String accountId() {
        if (closed) {
            throw new IllegalStateException("control-plane credentials are closed");
        }
        return accountId;
    }

    public char[] copyAccessKeyId() {
        return copyOpen(accessKeyId);
    }

    public char[] copyAccessKeySecret() {
        return copyOpen(accessKeySecret);
    }

    public char[] copySecurityToken() {
        return securityToken == null ? null : copyOpen(securityToken);
    }

    @Override
    public void close() {
        if (!closed) {
            Arrays.fill(accessKeyId, '\0');
            Arrays.fill(accessKeySecret, '\0');
            if (securityToken != null) {
                Arrays.fill(securityToken, '\0');
            }
            closed = true;
        }
    }

    private char[] copyOpen(char[] value) {
        if (closed) {
            throw new IllegalStateException("control-plane credentials are closed");
        }
        return Arrays.copyOf(value, value.length);
    }

    private static char[] requiredCopy(char[] value, String field) {
        if (value == null || value.length == 0) {
            throw new IllegalArgumentException(field + " is required");
        }
        return Arrays.copyOf(value, value.length);
    }

    private static char[] optionalCopy(char[] value) {
        return value == null || value.length == 0 ? null : Arrays.copyOf(value, value.length);
    }

    @Override
    public String toString() {
        return "ManagedFunctionControlPlaneCredentials[accountId=[REDACTED], accessKeyId=[REDACTED],"
                + " accessKeySecret=[REDACTED],"
                + " securityToken=" + (securityToken == null ? "absent" : "[REDACTED]") + "]";
    }
}
