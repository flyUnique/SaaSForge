package io.saasforge.app.sandbox.fileparsing;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.port.SandboxStageExecutorPort;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
@ConditionalOnClass({SandboxStageExecutorPort.class, SandboxExecutionFacade.class})
@ConditionalOnProperty(prefix = "saasforge.file-parsing.sandbox", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(FileParsingSandboxConfiguration.FileParsingSandboxProperties.class)
public class FileParsingSandboxConfiguration {

    @Bean
    @ConditionalOnBean(SandboxExecutionFacade.class)
    @ConditionalOnMissingBean(SandboxStageExecutorPort.class)
    SandboxStageExecutorPort fileParsingSandboxStageExecutor(
            SandboxExecutionFacade sandboxExecutionFacade,
            ObjectMapper objectMapper,
            FileParsingSandboxProperties properties
    ) {
        return new FileParsingSandboxStageExecutor(sandboxExecutionFacade, objectMapper, properties);
    }

    @ConfigurationProperties(prefix = "saasforge.file-parsing.sandbox")
    public static class FileParsingSandboxProperties {
        private String templateCode = "file-parse-python";
        private int templateVersion = 1;
        private String profileCode = "file-parse-small";
        private int profileVersion = 1;
        private String providerRouteCode = "file-parse-default";
        private int providerRouteVersion = 1;
        private String executable = "python3";
        private List<String> args = List.of("runner.py", "workspace/request.json", "workspace/result.json");
        private String cwd = "workspace";
        private String requestPath = "workspace/request.json";
        private String resultPath = "workspace/result.json";
        private Duration sandboxTtl = Duration.ofMinutes(10);
        private Duration waitTimeout = Duration.ofSeconds(30);
        private int cpuCount = 1;
        private long memoryBytes = 512 * 1024 * 1024L;
        private long outputBytes = 1024 * 1024L;
        private Duration wallClockTimeout = Duration.ofSeconds(30);
        private long maxResultBytes = 64 * 1024L;
        private Map<String, Binding> appBindings = new LinkedHashMap<>();

        String templateCodeFor(Long sourceAppId) {
            Binding binding = appBindings.get(String.valueOf(sourceAppId));
            if (binding != null && binding.getTemplateCode() != null && !binding.getTemplateCode().isBlank()) {
                return binding.getTemplateCode();
            }
            return templateCode;
        }

        int templateVersionFor(Long sourceAppId) {
            Binding binding = appBindings.get(String.valueOf(sourceAppId));
            if (binding != null && binding.getTemplateVersion() > 0) {
                return binding.getTemplateVersion();
            }
            return templateVersion;
        }

        String profileCodeFor(Long sourceAppId) {
            Binding binding = appBindings.get(String.valueOf(sourceAppId));
            if (binding != null && binding.getProfileCode() != null && !binding.getProfileCode().isBlank()) {
                return binding.getProfileCode();
            }
            return profileCode;
        }

        int profileVersionFor(Long sourceAppId) {
            Binding binding = appBindings.get(String.valueOf(sourceAppId));
            if (binding != null && binding.getProfileVersion() > 0) {
                return binding.getProfileVersion();
            }
            return profileVersion;
        }

        String providerRouteCodeFor(Long sourceAppId) {
            Binding binding = appBindings.get(String.valueOf(sourceAppId));
            if (binding != null && binding.getProviderRouteCode() != null
                    && !binding.getProviderRouteCode().isBlank()) {
                return binding.getProviderRouteCode();
            }
            return providerRouteCode;
        }

        int providerRouteVersionFor(Long sourceAppId) {
            Binding binding = appBindings.get(String.valueOf(sourceAppId));
            if (binding != null && binding.getProviderRouteVersion() > 0) {
                return binding.getProviderRouteVersion();
            }
            return providerRouteVersion;
        }

        void validate() {
            requireText(templateCode, "templateCode");
            positive(templateVersion, "templateVersion");
            requireText(profileCode, "profileCode");
            positive(profileVersion, "profileVersion");
            requireText(providerRouteCode, "providerRouteCode");
            positive(providerRouteVersion, "providerRouteVersion");
            requireText(executable, "executable");
            if (args == null || args.isEmpty()) {
                throw new IllegalArgumentException("args must not be empty");
            }
            args.forEach(argument -> requireText(argument, "argument"));
            requireText(cwd, "cwd");
            requireText(requestPath, "requestPath");
            requireText(resultPath, "resultPath");
            requireDuration(sandboxTtl, "sandboxTtl");
            requireDuration(waitTimeout, "waitTimeout");
            positive(cpuCount, "cpuCount");
            positive(memoryBytes, "memoryBytes");
            positive(outputBytes, "outputBytes");
            requireDuration(wallClockTimeout, "wallClockTimeout");
            positive(maxResultBytes, "maxResultBytes");
            appBindings.forEach((appId, binding) -> {
                requireText(appId, "app binding key");
                if (binding == null) {
                    throw new IllegalArgumentException("app binding must not be null");
                }
                binding.validate();
            });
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
        public String getExecutable() { return executable; }
        public void setExecutable(String executable) { this.executable = executable; }
        public List<String> getArgs() { return args; }
        public void setArgs(List<String> args) { this.args = args == null ? List.of() : List.copyOf(args); }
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
        public long getMaxResultBytes() { return maxResultBytes; }
        public void setMaxResultBytes(long maxResultBytes) { this.maxResultBytes = maxResultBytes; }
        public Map<String, Binding> getAppBindings() { return appBindings; }
        public void setAppBindings(Map<String, Binding> appBindings) {
            this.appBindings = appBindings == null ? new LinkedHashMap<>() : new LinkedHashMap<>(appBindings);
        }

        private static void requireDuration(Duration value, String name) {
            if (value == null || value.isZero() || value.isNegative()) {
                throw new IllegalArgumentException(name + " must be positive");
            }
        }

        private static void requireText(String value, String name) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(name + " must not be blank");
            }
        }

        private static void positive(long value, String name) {
            if (value <= 0) {
                throw new IllegalArgumentException(name + " must be positive");
            }
        }

        public static class Binding {
            private String templateCode;
            private int templateVersion;
            private String profileCode;
            private int profileVersion;
            private String providerRouteCode;
            private int providerRouteVersion;

            void validate() {
                if (templateCode != null && templateCode.isBlank()) {
                    throw new IllegalArgumentException("binding templateCode must not be blank");
                }
                if (templateVersion < 0) {
                    throw new IllegalArgumentException("binding templateVersion must not be negative");
                }
                if (profileCode != null && profileCode.isBlank()) {
                    throw new IllegalArgumentException("binding profileCode must not be blank");
                }
                if (profileVersion < 0) {
                    throw new IllegalArgumentException("binding profileVersion must not be negative");
                }
                if (providerRouteCode != null && providerRouteCode.isBlank()) {
                    throw new IllegalArgumentException("binding providerRouteCode must not be blank");
                }
                if (providerRouteVersion < 0) {
                    throw new IllegalArgumentException("binding providerRouteVersion must not be negative");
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
}
