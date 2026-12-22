package io.saasforge.app.auth.wecom;

import io.saasforge.app.auth.external.ExternalLoginVerifiedIdentity;

public interface WecomLoginGateway {
    ExternalLoginVerifiedIdentity resolve(WecomSsoPolicy policy, String code);
}
