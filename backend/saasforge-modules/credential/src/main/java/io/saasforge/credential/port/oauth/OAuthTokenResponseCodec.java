package io.saasforge.credential.port.oauth;

import io.saasforge.credential.core.oauth.model.OAuthTokenResponse;

public interface OAuthTokenResponseCodec {
    OAuthTokenResponse decode(int statusCode, byte[] body);
}
