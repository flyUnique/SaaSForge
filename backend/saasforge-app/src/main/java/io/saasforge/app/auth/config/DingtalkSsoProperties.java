package io.saasforge.app.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "saasforge.dingtalk.login", ignoreUnknownFields = false)
public class DingtalkSsoProperties {
    private List<TenantBinding> tenants = new ArrayList<>();

    public List<TenantBinding> getTenants() { return tenants; }
    public void setTenants(List<TenantBinding> value) { tenants = value == null ? new ArrayList<>() : new ArrayList<>(value); }

    public boolean configured() {
        if (tenants.isEmpty() || tenants.stream().allMatch(TenantBinding::blank)) {
            return false;
        }
        tenants.forEach(TenantBinding::validate);
        return true;
    }

    @Override
    public String toString() { return "DingtalkSsoProperties[tenantBindings=" + tenants.size() + "]"; }

    private static boolean present(String value) { return value != null && !value.isBlank(); }

    public static class TenantBinding {
        private Long tenantId;
        private String tenantCode;
        private String loginEntryCode;
        private String url;
        private String sourceCode;
        private String enterpriseNamespace;

        public Long getTenantId() { return tenantId; }
        public void setTenantId(Long value) { tenantId = value; }
        public String getTenantCode() { return tenantCode; }
        public void setTenantCode(String value) { tenantCode = value; }
        public String getLoginEntryCode() { return loginEntryCode; }
        public void setLoginEntryCode(String value) { loginEntryCode = value; }
        public String getUrl() { return url; }
        public void setUrl(String value) { url = value; }
        public String getSourceCode() { return sourceCode; }
        public void setSourceCode(String value) { sourceCode = value; }
        public String getEnterpriseNamespace() { return enterpriseNamespace; }
        public void setEnterpriseNamespace(String value) { enterpriseNamespace = value; }

        private void validate() {
            if (tenantId == null || tenantId <= 0 || !present(tenantCode) || !present(loginEntryCode)
                    || !present(url) || !present(sourceCode) || !present(enterpriseNamespace)) {
                throw new IllegalArgumentException("Incomplete DingTalk tenant binding");
            }
        }

        private boolean blank() {
            return tenantId == null && !present(tenantCode) && !present(loginEntryCode)
                    && !present(url) && !present(sourceCode) && !present(enterpriseNamespace);
        }
    }
}
