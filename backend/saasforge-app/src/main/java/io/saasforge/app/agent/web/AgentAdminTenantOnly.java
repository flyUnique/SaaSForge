package io.saasforge.app.agent.web;

import io.saasforge.app.web.security.RequireTenantType;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@RequireTenantType(
        value = "ADMIN",
        errorCode = "AGENT_ADMIN_TENANT_REQUIRED",
        message = "agent console is temporarily restricted to ADMIN tenants"
)
public @interface AgentAdminTenantOnly {
}
