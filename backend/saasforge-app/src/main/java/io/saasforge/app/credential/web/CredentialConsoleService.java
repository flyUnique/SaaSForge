package io.saasforge.app.credential.web;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.OAuthManagementService;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;

/** The session/IAM check applies to every management call, including safe reads. */
public record CredentialConsoleService(CurrentCredentialUser users, CredentialManagementService records,
        CredentialRepository repository, CredentialBindingService bindingService, CredentialBindingRepository bindings,
        OAuthManagementService oauthManagement, OAuthRepository oauth) {
    public SecurityContext context(String permission) { return users.require(SecurityContextHolder.requireContext(),permission); }
    public CredentialScope scope(SecurityContext context) { return new CredentialScope(context.appId(),context.tenantId()); }
    public CredentialRecord read(Long id) { var context=context("credential:record:read");return records.get(scope(context),id); }
}
