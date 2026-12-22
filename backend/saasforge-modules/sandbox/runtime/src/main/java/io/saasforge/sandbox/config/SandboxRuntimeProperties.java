package io.saasforge.sandbox.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

@ConfigurationProperties(prefix = "saasforge.sandbox")
public class SandboxRuntimeProperties {

    private boolean enabled;
    private Credentials credentials = new Credentials();
    private Execution execution = new Execution();

    public void validate() {
        if (credentials == null) {
            throw new IllegalArgumentException("Sandbox credential configuration is required");
        }
        byte[] activeKey = credentials.decodedActiveKey();
        wipe(activeKey);
    }

    public Credentials getCredentials() {
        return credentials;
    }

    public Execution getExecution() {
        return execution;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void setCredentials(Credentials credentials) {
        this.credentials = credentials == null ? new Credentials() : credentials;
    }

    public void setExecution(Execution execution) {
        this.execution = execution == null ? new Execution() : execution;
    }

    public static class Credentials {

        private String activeKeyVersion;
        private Map<String, String> keysByVersion = new LinkedHashMap<>();

        public String getActiveKeyVersion() {
            return activeKeyVersion;
        }

        public void setActiveKeyVersion(String activeKeyVersion) {
            this.activeKeyVersion = activeKeyVersion;
        }

        public Map<String, String> getKeysByVersion() {
            return keysByVersion;
        }

        public void setKeysByVersion(Map<String, String> keysByVersion) {
            this.keysByVersion = keysByVersion == null ? new LinkedHashMap<>() : new LinkedHashMap<>(keysByVersion);
        }

        public Map<String, byte[]> decodedKeysByVersion() {
            if (keysByVersion == null || keysByVersion.isEmpty()) {
                throw new IllegalArgumentException("Sandbox credential keyring is required");
            }
            Map<String, byte[]> decoded = new LinkedHashMap<>();
            keysByVersion.forEach((version, encoded) -> {
                String requiredVersion = requireText(version, "Sandbox credential key version");
                byte[] key;
                try {
                    key = Base64.getDecoder().decode(requireText(encoded, "Sandbox credential key"));
                } catch (IllegalArgumentException ex) {
                    throw new IllegalArgumentException("Sandbox credential key must be valid Base64", ex);
                }
                if (key.length != 32) {
                    throw new IllegalArgumentException("Sandbox credential key must be 32 bytes");
                }
                decoded.put(requiredVersion, key);
            });
            return decoded;
        }

        private byte[] decodedActiveKey() {
            Map<String, byte[]> decoded = decodedKeysByVersion();
            if (activeKeyVersion == null || activeKeyVersion.isBlank()) {
                throw new IllegalArgumentException("Sandbox active credential key version is required");
            }
            byte[] key = decoded.get(activeKeyVersion.trim());
            if (key == null) {
                throw new IllegalArgumentException("Sandbox active credential key version is unavailable");
            }
            return Arrays.copyOf(key, key.length);
        }
    }

    public static class Execution {

        private Duration pollInterval = Duration.ofMillis(200);
        private long defaultInlineOutputBytes = 4096L;
        private Map<String, SystemActor> systemActors = new LinkedHashMap<>();

        public Duration getPollInterval() {
            return pollInterval;
        }

        public void setPollInterval(Duration pollInterval) {
            this.pollInterval = pollInterval == null ? Duration.ofMillis(200) : pollInterval;
        }

        public long getDefaultInlineOutputBytes() {
            return defaultInlineOutputBytes;
        }

        public void setDefaultInlineOutputBytes(long defaultInlineOutputBytes) {
            this.defaultInlineOutputBytes = defaultInlineOutputBytes;
        }

        public Map<String, SystemActor> getSystemActors() {
            return systemActors;
        }

        public void setSystemActors(Map<String, SystemActor> systemActors) {
            this.systemActors = systemActors == null ? new LinkedHashMap<>() : new LinkedHashMap<>(systemActors);
        }

        public static class SystemActor {

            private boolean enabled = true;
            private String templateCode;
            private int templateVersion;
            private String profileCode;
            private int profileVersion;
            private String providerRouteCode;
            private int providerRouteVersion;
            private Duration maximumWait = Duration.ofMinutes(5);
            private long maximumInlineOutputBytes = 4096L;

            public boolean isEnabled() {
                return enabled;
            }

            public void setEnabled(boolean enabled) {
                this.enabled = enabled;
            }

            public String getTemplateCode() {
                return templateCode;
            }

            public void setTemplateCode(String templateCode) {
                this.templateCode = templateCode;
            }

            public int getTemplateVersion() {
                return templateVersion;
            }

            public void setTemplateVersion(int templateVersion) {
                this.templateVersion = templateVersion;
            }

            public String getProfileCode() {
                return profileCode;
            }

            public void setProfileCode(String profileCode) {
                this.profileCode = profileCode;
            }

            public int getProfileVersion() {
                return profileVersion;
            }

            public void setProfileVersion(int profileVersion) {
                this.profileVersion = profileVersion;
            }

            public String getProviderRouteCode() {
                return providerRouteCode;
            }

            public void setProviderRouteCode(String providerRouteCode) {
                this.providerRouteCode = providerRouteCode;
            }

            public int getProviderRouteVersion() {
                return providerRouteVersion;
            }

            public void setProviderRouteVersion(int providerRouteVersion) {
                this.providerRouteVersion = providerRouteVersion;
            }

            public Duration getMaximumWait() {
                return maximumWait;
            }

            public void setMaximumWait(Duration maximumWait) {
                this.maximumWait = maximumWait;
            }

            public long getMaximumInlineOutputBytes() {
                return maximumInlineOutputBytes;
            }

            public void setMaximumInlineOutputBytes(long maximumInlineOutputBytes) {
                this.maximumInlineOutputBytes = maximumInlineOutputBytes;
            }
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static void wipe(byte[] value) {
        if (value != null) {
            Arrays.fill(value, (byte) 0);
        }
    }
}
