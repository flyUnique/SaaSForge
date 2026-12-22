package io.saasforge.app.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "saasforge.wecom.login", ignoreUnknownFields = false)
public class WecomSsoProperties {
    private String backendBaseUrl;
    private String frontendBaseUrl;
    private List<TenantBinding> tenants = new ArrayList<>();

    public String getBackendBaseUrl() { return backendBaseUrl; }
    public void setBackendBaseUrl(String value) { backendBaseUrl = value; }
    public String getFrontendBaseUrl() { return frontendBaseUrl; }
    public void setFrontendBaseUrl(String value) { frontendBaseUrl = value; }
    public List<TenantBinding> getTenants() { return tenants; }
    public void setTenants(List<TenantBinding> value) { tenants = value == null ? new ArrayList<>() : new ArrayList<>(value); }

    public boolean configured() {
        if (tenants.isEmpty() || tenants.stream().allMatch(TenantBinding::blank)) {
            return false;
        }
        if (!present(backendBaseUrl) || !present(frontendBaseUrl)) {
            throw new IllegalArgumentException("Enterprise WeChat callback endpoints are required for tenant bindings");
        }
        tenants.forEach(TenantBinding::validate);
        return true;
    }

    @Override
    public String toString() { return "WecomSsoProperties[tenantBindings=" + tenants.size() + ",credentials=redacted]"; }

    private static boolean present(String value) { return value != null && !value.isBlank(); }

    public static class TenantBinding {
        private Long tenantId;
        private String tenantCode;
        private String loginEntryCode;
        private String corpId;
        private String agentId;
        private String secret;
        private String sourceCode;
        private String enterpriseNamespace;
        private long departmentId = 1L;

        public Long getTenantId() { return tenantId; }
        public void setTenantId(Long value) { tenantId = value; }
        public String getTenantCode() { return tenantCode; }
        public void setTenantCode(String value) { tenantCode = value; }
        public String getLoginEntryCode() { return loginEntryCode; }
        public void setLoginEntryCode(String value) { loginEntryCode = value; }
        public String getCorpId() { return corpId; }
        public void setCorpId(String value) { corpId = value; }
        public String getAgentId() { return agentId; }
        public void setAgentId(String value) { agentId = value; }
        public String getSecret() { return secret; }
        public void setSecret(String value) { secret = value; }
        public String getSourceCode() { return sourceCode; }
        public void setSourceCode(String value) { sourceCode = value; }
        public String getEnterpriseNamespace() { return enterpriseNamespace; }
        public void setEnterpriseNamespace(String value) { enterpriseNamespace = value; }
        public long getDepartmentId() { return departmentId; }
        public void setDepartmentId(long value) { departmentId = value; }

        private void validate() {
            if (tenantId == null || tenantId <= 0 || !present(tenantCode) || !present(loginEntryCode)
                    || !present(corpId) || !present(agentId) || !present(secret)
                    || !present(sourceCode) || !present(enterpriseNamespace) || departmentId <= 0) {
                throw new IllegalArgumentException("Incomplete Enterprise WeChat tenant binding");
            }
        }

        private boolean blank() {
            return tenantId == null && !present(tenantCode) && !present(loginEntryCode)
                    && !present(corpId) && !present(agentId) && !present(secret)
                    && !present(sourceCode) && !present(enterpriseNamespace);
        }
    }
}
