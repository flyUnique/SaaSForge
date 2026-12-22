package io.saasforge.httpclient.core.model;

public enum HttpAuthType {
    NONE,
    BASIC,
    BEARER,
    API_KEY,
    OAUTH2_CLIENT_CREDENTIALS,
    OAUTH2_AUTHORIZATION_CODE,
    HTTP_MESSAGE_SIGNATURE,
    AWS_SIGV4
}
