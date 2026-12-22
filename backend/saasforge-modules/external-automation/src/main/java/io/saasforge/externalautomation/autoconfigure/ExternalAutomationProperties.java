package io.saasforge.externalautomation.autoconfigure;

import io.saasforge.externalautomation.adapter.crypto.AesGcmExternalCredentialCipher;
import io.saasforge.externalautomation.domain.ExternalAutomationExecutionMode;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@ConfigurationProperties(prefix = "saasforge.external-automation")
public class ExternalAutomationProperties implements InitializingBean {

    private boolean enabled;
    private String encryptionKey;
    private String encryptionKeyVersion = "v1";
    private String functionTransportEncryptionKey;
    private String loginFingerprintSecret;
    private Map<String, String> decryptionKeys = Map.of();
    private Duration requestTimeout = Duration.ofSeconds(60);
    private Duration callbackTimeout = Duration.ofMinutes(10);
    private Duration challengeTtl = Duration.ofMinutes(5);
    private int checkpointMaxBytes = 65536;
    private int maxMfaAttempts = 3;
    private ExternalAutomationExecutionMode executionMode = ExternalAutomationExecutionMode.MANAGED_FUNCTION;
    private final SandboxProperties sandbox = new SandboxProperties();

    @Override
    public void afterPropertiesSet() {
        validate();
    }

    public void validate() {
        if (!enabled) {
            return;
        }
        new AesGcmExternalCredentialCipher(encryptionKey);
        decryptionKeys.forEach((version, key) -> {
            requireText(version, "decryptionKeys version");
            new AesGcmExternalCredentialCipher(key);
        });
        new AesGcmExternalCredentialCipher(functionTransportEncryptionKey);
        if (Objects.equals(encryptionKey, functionTransportEncryptionKey)) {
            throw new IllegalArgumentException("external automation functionTransportEncryptionKey must differ from encryptionKey");
        }
        requireText(encryptionKeyVersion, "encryptionKeyVersion");
        requireText(loginFingerprintSecret, "loginFingerprintSecret");
        if (requestTimeout == null || requestTimeout.isNegative() || requestTimeout.isZero()) {
            throw new IllegalArgumentException("external automation requestTimeout must be positive");
        }
        if (callbackTimeout == null || callbackTimeout.isNegative() || callbackTimeout.isZero()) {
            throw new IllegalArgumentException("external automation callbackTimeout must be positive");
        }
        if (challengeTtl == null || challengeTtl.isNegative() || challengeTtl.isZero()) {
            throw new IllegalArgumentException("external automation challengeTtl must be positive");
        }
        if (checkpointMaxBytes < 1 || checkpointMaxBytes > 65536) {
            throw new IllegalArgumentException("external automation checkpointMaxBytes must be between 1 and 65536");
        }
        if (maxMfaAttempts < 1) {
            throw new IllegalArgumentException("external automation maxMfaAttempts must be at least 1");
        }
        if (executionMode == null) {
            throw new IllegalArgumentException("external automation executionMode is required");
        }
        if (executionMode == ExternalAutomationExecutionMode.SANDBOX) {
            sandbox.validate();
        }
    }

    public boolean isEnabled() { return enabled; }
    public Duration getCallbackTimeout() { return callbackTimeout; }
    public void setCallbackTimeout(Duration callbackTimeout) { this.callbackTimeout = callbackTimeout; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getEncryptionKey() { return encryptionKey; }
    public void setEncryptionKey(String encryptionKey) { this.encryptionKey = encryptionKey; }
    public String getEncryptionKeyVersion() { return encryptionKeyVersion; }
    public void setEncryptionKeyVersion(String encryptionKeyVersion) { this.encryptionKeyVersion = encryptionKeyVersion; }
    public String getFunctionTransportEncryptionKey() { return functionTransportEncryptionKey; }
    public void setFunctionTransportEncryptionKey(String functionTransportEncryptionKey) { this.functionTransportEncryptionKey = functionTransportEncryptionKey; }
    public String getLoginFingerprintSecret() { return loginFingerprintSecret; }
    public void setLoginFingerprintSecret(String loginFingerprintSecret) { this.loginFingerprintSecret = loginFingerprintSecret; }
    public Map<String, String> getDecryptionKeys() { return Map.copyOf(decryptionKeys); }
    public void setDecryptionKeys(Map<String, String> decryptionKeys) {
        this.decryptionKeys = decryptionKeys == null ? Map.of() : Map.copyOf(decryptionKeys);
    }
    public Duration getRequestTimeout() { return requestTimeout; }
    public void setRequestTimeout(Duration requestTimeout) { this.requestTimeout = requestTimeout; }
    public Duration getChallengeTtl() { return challengeTtl; }
    public void setChallengeTtl(Duration challengeTtl) { this.challengeTtl = challengeTtl; }
    public int getCheckpointMaxBytes() { return checkpointMaxBytes; }
    public void setCheckpointMaxBytes(int checkpointMaxBytes) { this.checkpointMaxBytes = checkpointMaxBytes; }
    public int getMaxMfaAttempts() { return maxMfaAttempts; }
    public void setMaxMfaAttempts(int maxMfaAttempts) { this.maxMfaAttempts = maxMfaAttempts; }
    public ExternalAutomationExecutionMode getExecutionMode() { return executionMode; }
    public void setExecutionMode(ExternalAutomationExecutionMode executionMode) { this.executionMode = executionMode; }
    public SandboxProperties getSandbox() { return sandbox; }

    public static class SandboxProperties {
        private String templateCode;
        private int templateVersion = 1;
        private String profileCode;
        private int profileVersion = 1;
        private String providerRouteCode;
        private int providerRouteVersion = 1;
        private String executable;
        private List<String> args = new ArrayList<>();
        private String cwd = "workspace";
        private String requestPath = "workspace/request.json";
        private String resultPath = "workspace/result.json";
        private Duration sandboxTtl = Duration.ofMinutes(10);
        private Duration waitTimeout = Duration.ofSeconds(60);
        private int cpuCount = 2;
        private long memoryBytes = 512L * 1024L * 1024L;
        private long outputBytes = 1024L * 1024L;
        private Duration wallClockTimeout = Duration.ofSeconds(60);
        private int maxResultBytes = 65536;
        private Map<String, Binding> appBindings = new LinkedHashMap<>();

        public void validate() {
            requireText(templateCode, "sandbox templateCode");
            if (templateVersion < 1) {
                throw new IllegalArgumentException("external automation sandbox templateVersion must be positive");
            }
            requireText(profileCode, "sandbox profileCode");
            if (profileVersion < 1) {
                throw new IllegalArgumentException("external automation sandbox profileVersion must be positive");
            }
            requireText(providerRouteCode, "sandbox providerRouteCode");
            if (providerRouteVersion < 1) {
                throw new IllegalArgumentException("external automation sandbox providerRouteVersion must be positive");
            }
            requireText(executable, "sandbox executable");
            args = boundedTextList(args, "sandbox args");
            requireText(cwd, "sandbox cwd");
            requireText(requestPath, "sandbox requestPath");
            requireText(resultPath, "sandbox resultPath");
            positiveDuration(sandboxTtl, "sandboxTtl");
            positiveDuration(waitTimeout, "waitTimeout");
            positiveDuration(wallClockTimeout, "wallClockTimeout");
            if (cpuCount < 1) {
                throw new IllegalArgumentException("external automation sandbox cpuCount must be positive");
            }
            if (memoryBytes < 1 || outputBytes < 1) {
                throw new IllegalArgumentException("external automation sandbox resource limits must be positive");
            }
            if (maxResultBytes < 1 || maxResultBytes > 65536) {
                throw new IllegalArgumentException("external automation sandbox maxResultBytes must be between 1 and 65536");
            }
            appBindings.forEach((appId, binding) -> {
                requireText(appId, "sandbox app binding appId");
                Objects.requireNonNull(binding, "sandbox app binding must not be null").validate();
            });
        }

        public String templateCodeFor(Long sourceAppId) {
            Binding binding = bindingFor(sourceAppId);
            return binding == null || !hasText(binding.templateCode) ? templateCode : binding.templateCode;
        }

        public int templateVersionFor(Long sourceAppId) {
            Binding binding = bindingFor(sourceAppId);
            return binding == null || binding.templateVersion < 1 ? templateVersion : binding.templateVersion;
        }

        public String profileCodeFor(Long sourceAppId) {
            Binding binding = bindingFor(sourceAppId);
            return binding == null || !hasText(binding.profileCode) ? profileCode : binding.profileCode;
        }

        public int profileVersionFor(Long sourceAppId) {
            Binding binding = bindingFor(sourceAppId);
            return binding == null || binding.profileVersion < 1 ? profileVersion : binding.profileVersion;
        }

        public String providerRouteCodeFor(Long sourceAppId) {
            Binding binding = bindingFor(sourceAppId);
            return binding == null || !hasText(binding.providerRouteCode)
                    ? providerRouteCode
                    : binding.providerRouteCode;
        }

        public int providerRouteVersionFor(Long sourceAppId) {
            Binding binding = bindingFor(sourceAppId);
            return binding == null || binding.providerRouteVersion < 1
                    ? providerRouteVersion
                    : binding.providerRouteVersion;
        }

        private Binding bindingFor(Long sourceAppId) {
            if (sourceAppId == null) {
                return null;
            }
            return appBindings.get(sourceAppId.toString());
        }

        public String getTemplateCode() { return templateCode; }
        public void setTemplateCode(String templateCode) { this.templateCode = templateCode; }
        public int getTemplateVersion() { return templateVersion; }
        public void setTemplateVersion(int templateVersion) { this.templateVersion = templateVersion; }
        public String getProfileCode() { return profileCode; }
        public void setProfileCode(String profileCode) { this.profileCode = profileCode; }
        public int getProfileVersion() { return profileVersion; }
        public void setProfileVersion(int profileVersion) { this.profileVersion = profileVersion; }
        public String getProviderRouteCode() { return providerRouteCode; }
        public void setProviderRouteCode(String providerRouteCode) { this.providerRouteCode = providerRouteCode; }
        public int getProviderRouteVersion() { return providerRouteVersion; }
        public void setProviderRouteVersion(int providerRouteVersion) { this.providerRouteVersion = providerRouteVersion; }
        public String getExecutable() { return executable; }
        public void setExecutable(String executable) { this.executable = executable; }
        public List<String> getArgs() { return List.copyOf(args); }
        public void setArgs(List<String> args) {
            this.args = args == null ? new ArrayList<>() : new ArrayList<>(args);
        }
        public String getCwd() { return cwd; }
        public void setCwd(String cwd) { this.cwd = cwd; }
        public String getRequestPath() { return requestPath; }
        public void setRequestPath(String requestPath) { this.requestPath = requestPath; }
        public String getResultPath() { return resultPath; }
        public void setResultPath(String resultPath) { this.resultPath = resultPath; }
        public Duration getSandboxTtl() { return sandboxTtl; }
        public void setSandboxTtl(Duration sandboxTtl) { this.sandboxTtl = sandboxTtl; }
        public Duration getWaitTimeout() { return waitTimeout; }
        public void setWaitTimeout(Duration waitTimeout) { this.waitTimeout = waitTimeout; }
        public int getCpuCount() { return cpuCount; }
        public void setCpuCount(int cpuCount) { this.cpuCount = cpuCount; }
        public long getMemoryBytes() { return memoryBytes; }
        public void setMemoryBytes(long memoryBytes) { this.memoryBytes = memoryBytes; }
        public long getOutputBytes() { return outputBytes; }
        public void setOutputBytes(long outputBytes) { this.outputBytes = outputBytes; }
        public Duration getWallClockTimeout() { return wallClockTimeout; }
        public void setWallClockTimeout(Duration wallClockTimeout) { this.wallClockTimeout = wallClockTimeout; }
        public int getMaxResultBytes() { return maxResultBytes; }
        public void setMaxResultBytes(int maxResultBytes) { this.maxResultBytes = maxResultBytes; }
        public Map<String, Binding> getAppBindings() { return appBindings; }
        public void setAppBindings(Map<String, Binding> appBindings) {
            this.appBindings = appBindings == null ? new LinkedHashMap<>() : new LinkedHashMap<>(appBindings);
        }

        public static class Binding {
            private String templateCode;
            private int templateVersion;
            private String profileCode;
            private int profileVersion;
            private String providerRouteCode;
            private int providerRouteVersion;

            private void validate() {
                if (hasText(templateCode) && templateVersion < 1) {
                    throw new IllegalArgumentException("external automation sandbox binding templateVersion must be positive");
                }
                if (templateVersion > 0 && !hasText(templateCode)) {
                    throw new IllegalArgumentException(
                            "external automation sandbox binding templateCode is required with templateVersion");
                }
                if (hasText(profileCode) && profileVersion < 1) {
                    throw new IllegalArgumentException("external automation sandbox binding profileVersion must be positive");
                }
                if (profileVersion > 0 && !hasText(profileCode)) {
                    throw new IllegalArgumentException(
                            "external automation sandbox binding profileCode is required with profileVersion");
                }
                if (hasText(providerRouteCode) && providerRouteVersion < 1) {
                    throw new IllegalArgumentException(
                            "external automation sandbox binding providerRouteVersion must be positive");
                }
                if (providerRouteVersion > 0 && !hasText(providerRouteCode)) {
                    throw new IllegalArgumentException(
                            "external automation sandbox binding providerRouteCode is required with providerRouteVersion");
                }
            }

            public String getTemplateCode() { return templateCode; }
            public void setTemplateCode(String templateCode) { this.templateCode = templateCode; }
            public int getTemplateVersion() { return templateVersion; }
            public void setTemplateVersion(int templateVersion) { this.templateVersion = templateVersion; }
            public String getProfileCode() { return profileCode; }
            public void setProfileCode(String profileCode) { this.profileCode = profileCode; }
            public int getProfileVersion() { return profileVersion; }
            public void setProfileVersion(int profileVersion) { this.profileVersion = profileVersion; }
            public String getProviderRouteCode() { return providerRouteCode; }
            public void setProviderRouteCode(String providerRouteCode) { this.providerRouteCode = providerRouteCode; }
            public int getProviderRouteVersion() { return providerRouteVersion; }
            public void setProviderRouteVersion(int providerRouteVersion) {
                this.providerRouteVersion = providerRouteVersion;
            }
        }
    }

    private static boolean hasText(Object value) {
        return value != null && !String.valueOf(value).isBlank();
    }

    private static java.net.URI parseEndpoint(String value, String field) {
        try {
            return java.net.URI.create(requireText(value, field));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("external automation " + field + " must be a valid endpoint", exception);
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("external automation " + field + " is required");
        }
        return value;
    }

    private static Duration positiveDuration(Duration value, String field) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException("external automation " + field + " must be positive");
        }
        return value;
    }

    private static List<String> boundedTextList(List<String> values, String field) {
        if (values == null) {
            return List.of();
        }
        if (values.size() > 64) {
            throw new IllegalArgumentException("external automation " + field + " has too many values");
        }
        return values.stream()
                .map(value -> requireText(value, field + " value"))
                .toList();
    }


}
