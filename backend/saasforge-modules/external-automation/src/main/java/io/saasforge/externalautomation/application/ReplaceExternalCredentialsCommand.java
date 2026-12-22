package io.saasforge.externalautomation.application;

import io.saasforge.security.SecurityContext;
import java.util.Objects;

/** Account association change, never a secret replacement; rotation belongs to credential management. */
public record ReplaceExternalCredentialsCommand(SecurityContext context,Long accountId,long expectedVersion,Long credentialId,Long oauthConnectionId) {
    public ReplaceExternalCredentialsCommand {
        Objects.requireNonNull(context);
        if(accountId==null || accountId<=0 || expectedVersion<0 || credentialId==null || credentialId<=0 || oauthConnectionId!=null && oauthConnectionId<=0)throw new IllegalArgumentException("EXTERNAL_ACCOUNT_BINDING_INVALID");
    }
}
