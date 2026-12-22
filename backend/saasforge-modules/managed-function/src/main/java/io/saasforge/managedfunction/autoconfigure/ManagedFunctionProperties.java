package io.saasforge.managedfunction.autoconfigure;

import io.saasforge.managedfunction.adapter.remote.ManagedFunctionEndpointPolicy;
import io.saasforge.managedfunction.application.ManagedFunctionControlPlaneProfile;
import io.saasforge.managedfunction.application.ManagedFunctionRouteValidator;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionRoutingType;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionEndpointValidator;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;

import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@ConfigurationProperties(prefix = "saasforge.managed-function")
public class ManagedFunctionProperties implements InitializingBean, EnvironmentAware {

    private boolean allowInsecureHttp;
    private Set<String> trustedInternalHosts = Set.of();
    private Map<String, LogicalFunctionProperties> logicalFunctions = Map.of();
    private Map<String, ControlPlaneProperties> controlPlanes = Map.of();
    private boolean bootstrapFromConfig = true;
    private Environment environment;
    private ManagedFunctionEndpointPolicy.HostResolver hostResolver = InetAddress::getAllByName;

    @Override
    public void afterPropertiesSet() {
        validate();
    }

    public void validate() {
        logicalFunctions.forEach(this::validateLogicalFunction);
        controlPlaneProfiles();
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    public Set<String> getTrustedInternalHosts() {
        return Set.copyOf(trustedInternalHosts);
    }

    public void setTrustedInternalHosts(Set<String> trustedInternalHosts) {
        this.trustedInternalHosts = trustedInternalHosts == null ? Set.of() : Set.copyOf(trustedInternalHosts);
    }

    public Map<String, LogicalFunctionProperties> getLogicalFunctions() {
        return Map.copyOf(logicalFunctions);
    }

    public void setLogicalFunctions(Map<String, LogicalFunctionProperties> logicalFunctions) {
        this.logicalFunctions = logicalFunctions == null ? Map.of() : Map.copyOf(logicalFunctions);
    }

    public Map<String, ControlPlaneProperties> getControlPlanes() {
        return Map.copyOf(controlPlanes);
    }

    public void setControlPlanes(Map<String, ControlPlaneProperties> controlPlanes) {
        this.controlPlanes = controlPlanes == null ? Map.of() : Map.copyOf(controlPlanes);
    }

    public List<ManagedFunctionControlPlaneProfile> controlPlaneProfiles() {
        return controlPlanes.entrySet().stream()
                .map(entry -> entry.getValue().toProfile(entry.getKey()))
                .toList();
    }

    public boolean isBootstrapFromConfig() {
        return bootstrapFromConfig;
    }

    public void setBootstrapFromConfig(boolean bootstrapFromConfig) {
        this.bootstrapFromConfig = bootstrapFromConfig;
    }

    void setHostResolver(ManagedFunctionEndpointPolicy.HostResolver hostResolver) {
        this.hostResolver = Objects.requireNonNull(hostResolver, "hostResolver must not be null");
    }

    public List<ManagedFunctionTargetSnapshot> targetSnapshots(String functionCode) {
        LogicalFunctionProperties logicalFunction = logicalFunctions.get(
                requireUnpaddedText(functionCode, "functionCode"));
        if (logicalFunction == null) {
            throw new IllegalArgumentException(
                    "managed function logical function is not configured: " + functionCode);
        }
        validateLogicalFunction(functionCode, logicalFunction);
        return logicalFunction.targets.stream()
                .map(target -> target.toDraft().toSnapshot(logicalFunction.routeConfigVersion))
                .toList();
    }

    private void validateLogicalFunction(String functionCode, LogicalFunctionProperties logicalFunction) {
        requireUnpaddedText(functionCode, "logicalFunctions code");
        if (logicalFunction == null) {
            throw new IllegalArgumentException(
                    "managed function logicalFunctions[" + functionCode + "] is required");
        }
        List<ManagedFunctionRouteValidator.TargetDraft> targets = logicalFunction.targets == null
                ? null
                : logicalFunction.targets.stream()
                .map(target -> target == null ? null : target.toDraft())
                .toList();
        new ManagedFunctionRouteValidator(endpointValidator()).validate(
                logicalFunction.routeConfigVersion,
                targets
        );
    }

    ManagedFunctionEndpointValidator endpointValidator() {
        boolean production = environment != null
                && Arrays.asList(environment.getActiveProfiles()).contains("prod");
        return new ManagedFunctionEndpointPolicy(
                allowInsecureHttp,
                trustedInternalHosts,
                production,
                hostResolver
        );
    }

    private static String requireUnpaddedText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("managed function " + field + " is required");
        }
        if (!value.equals(value.trim())) {
            throw new IllegalArgumentException(
                    "managed function " + field + " must not have surrounding whitespace");
        }
        return value;
    }

    private static long requirePositive(Long value, String message) {
        if (value == null || value <= 0) {
            throw new IllegalStateException(message);
        }
        return value;
    }

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = Objects.requireNonNull(environment, "environment must not be null");
    }

    public static class LogicalFunctionProperties {
        private String routeConfigVersion;
        private List<TargetProperties> targets = List.of();

        public String getRouteConfigVersion() {
            return routeConfigVersion;
        }

        public void setRouteConfigVersion(String routeConfigVersion) {
            this.routeConfigVersion = routeConfigVersion;
        }

        public List<TargetProperties> getTargets() {
            return List.copyOf(targets);
        }

        public void setTargets(List<TargetProperties> targets) {
            this.targets = targets == null ? List.of() : List.copyOf(targets);
        }
    }

    public static class TargetProperties {
        private String code;
        private String platform;
        private String transport;
        private String invocationMode;
        private int weight;
        private boolean enabled = true;
        private String controlPlaneProfileCode;
        private String region;
        private String functionName;
        private String qualifier;
        private String endpoint;
        private String sessionRoutingType;
        private String sessionRoutingKeyName;
        private Duration timeout = Duration.ofSeconds(60);

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }

        public String getPlatform() {
            return platform;
        }

        public void setPlatform(String platform) {
            this.platform = platform;
        }

        public String getTransport() {
            return transport;
        }

        public void setTransport(String transport) {
            this.transport = transport;
        }

        public String getInvocationMode() {
            return invocationMode;
        }

        public void setInvocationMode(String invocationMode) {
            this.invocationMode = invocationMode;
        }

        public int getWeight() {
            return weight;
        }

        public void setWeight(int weight) {
            this.weight = weight;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getControlPlaneProfileCode() {
            return controlPlaneProfileCode;
        }

        public void setControlPlaneProfileCode(String controlPlaneProfileCode) {
            this.controlPlaneProfileCode = controlPlaneProfileCode;
        }

        public String getRegion() {
            return region;
        }

        public void setRegion(String region) {
            this.region = region;
        }

        public String getFunctionName() {
            return functionName;
        }

        public void setFunctionName(String functionName) {
            this.functionName = functionName;
        }

        public String getQualifier() {
            return qualifier;
        }

        public void setQualifier(String qualifier) {
            this.qualifier = qualifier;
        }

        public String getEndpoint() {
            return endpoint;
        }

        public void setEndpoint(String endpoint) {
            this.endpoint = endpoint;
        }

        public String getSessionRoutingType() {
            return sessionRoutingType;
        }

        public void setSessionRoutingType(String sessionRoutingType) {
            this.sessionRoutingType = sessionRoutingType;
        }

        public String getSessionRoutingKeyName() {
            return sessionRoutingKeyName;
        }

        public void setSessionRoutingKeyName(String sessionRoutingKeyName) {
            this.sessionRoutingKeyName = sessionRoutingKeyName;
        }

        public Duration getTimeout() {
            return timeout;
        }

        public void setTimeout(Duration timeout) {
            this.timeout = timeout;
        }

        private ManagedFunctionRouteValidator.TargetDraft toDraft() {
            return new ManagedFunctionRouteValidator.TargetDraft(
                    code,
                    ManagedFunctionPlatform.valueOf(requireUnpaddedText(platform, "platform")),
                    ManagedFunctionTransport.valueOf(requireUnpaddedText(transport, "transport")),
                    InvocationMode.valueOf(requireUnpaddedText(invocationMode, "invocationMode")),
                    weight,
                    enabled,
                    controlPlaneProfileCode,
                    region,
                    functionName,
                    qualifier,
                    endpoint == null || endpoint.isBlank() ? null : URI.create(endpoint),
                    new ManagedFunctionSessionRouting(
                            ManagedFunctionSessionRoutingType.valueOf(
                                    requireUnpaddedText(sessionRoutingType, "sessionRoutingType")),
                            sessionRoutingKeyName),
                    timeout
            );
        }
    }

    public static class ControlPlaneProperties {
        private ManagedFunctionPlatform platform;
        private Set<String> allowedAccountIds = Set.of();
        private Set<String> allowedRegions = Set.of();
        private Set<String> allowedFunctionNames = Set.of();
        private Set<String> allowedQualifiers = Set.of();
        private Long sourceAppId;
        private String accountId;
        private Long credentialId;

        public Long getSourceAppId() { return sourceAppId; }
        public void setSourceAppId(Long value) { sourceAppId = value; }
        public String getAccountId() { return accountId; }
        public void setAccountId(String value) { accountId = value; }
        public Long getCredentialId() { return credentialId; }
        public void setCredentialId(Long value) { credentialId = value; }

        private String credentialRef;
        private Duration maximumSessionTtl = Duration.ofHours(24);
        private Duration maximumIdleTimeout = Duration.ofHours(1);
        private Duration maximumPauseDuration = Duration.ofHours(24);
        private boolean nativePauseResumeEnabled = true;
        private boolean preservesMemoryOnPause;
        private boolean dynamicWorkspaceMount;
        private boolean sessionIsolationEnabled = true;

        public ManagedFunctionPlatform getPlatform() {
            return platform;
        }

        public void setPlatform(ManagedFunctionPlatform platform) {
            this.platform = platform;
        }

        public Set<String> getAllowedAccountIds() {
            return Set.copyOf(allowedAccountIds);
        }

        public void setAllowedAccountIds(Set<String> allowedAccountIds) {
            this.allowedAccountIds = allowedAccountIds == null ? Set.of() : Set.copyOf(allowedAccountIds);
        }

        public Set<String> getAllowedRegions() {
            return Set.copyOf(allowedRegions);
        }

        public void setAllowedRegions(Set<String> allowedRegions) {
            this.allowedRegions = allowedRegions == null ? Set.of() : Set.copyOf(allowedRegions);
        }

        public Set<String> getAllowedFunctionNames() {
            return Set.copyOf(allowedFunctionNames);
        }

        public void setAllowedFunctionNames(Set<String> allowedFunctionNames) {
            this.allowedFunctionNames = allowedFunctionNames == null ? Set.of() : Set.copyOf(allowedFunctionNames);
        }

        public Set<String> getAllowedQualifiers() {
            return Set.copyOf(allowedQualifiers);
        }

        public void setAllowedQualifiers(Set<String> allowedQualifiers) {
            this.allowedQualifiers = allowedQualifiers == null ? Set.of() : Set.copyOf(allowedQualifiers);
        }

        public String getCredentialRef() {
            return credentialRef;
        }

        public void setCredentialRef(String credentialRef) {
            this.credentialRef = credentialRef;
        }

        public Duration getMaximumSessionTtl() {
            return maximumSessionTtl;
        }

        public void setMaximumSessionTtl(Duration maximumSessionTtl) {
            this.maximumSessionTtl = maximumSessionTtl;
        }

        public Duration getMaximumIdleTimeout() {
            return maximumIdleTimeout;
        }

        public void setMaximumIdleTimeout(Duration maximumIdleTimeout) {
            this.maximumIdleTimeout = maximumIdleTimeout;
        }

        public Duration getMaximumPauseDuration() {
            return maximumPauseDuration;
        }

        public void setMaximumPauseDuration(Duration maximumPauseDuration) {
            this.maximumPauseDuration = maximumPauseDuration;
        }

        public boolean isNativePauseResumeEnabled() {
            return nativePauseResumeEnabled;
        }

        public void setNativePauseResumeEnabled(boolean nativePauseResumeEnabled) {
            this.nativePauseResumeEnabled = nativePauseResumeEnabled;
        }

        public boolean isPreservesMemoryOnPause() {
            return preservesMemoryOnPause;
        }

        public void setPreservesMemoryOnPause(boolean preservesMemoryOnPause) {
            this.preservesMemoryOnPause = preservesMemoryOnPause;
        }

        public boolean isDynamicWorkspaceMount() {
            return dynamicWorkspaceMount;
        }

        public void setDynamicWorkspaceMount(boolean dynamicWorkspaceMount) {
            this.dynamicWorkspaceMount = dynamicWorkspaceMount;
        }

        public boolean isSessionIsolationEnabled() {
            return sessionIsolationEnabled;
        }

        public void setSessionIsolationEnabled(boolean sessionIsolationEnabled) {
            this.sessionIsolationEnabled = sessionIsolationEnabled;
        }

        private ManagedFunctionControlPlaneProfile toProfile(String code) {
            return new ManagedFunctionControlPlaneProfile(
                    code,
                    platform,
                    allowedAccountIds,
                    allowedRegions,
                    allowedFunctionNames,
                    allowedQualifiers,
                    credentialRef,
                    maximumSessionTtl,
                    maximumIdleTimeout,
                    maximumPauseDuration,
                    nativePauseResumeEnabled,
                    preservesMemoryOnPause,
                    dynamicWorkspaceMount,
                    sessionIsolationEnabled
            );
        }
    }
}
