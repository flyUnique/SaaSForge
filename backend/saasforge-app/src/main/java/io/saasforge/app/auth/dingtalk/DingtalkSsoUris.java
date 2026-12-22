package io.saasforge.app.auth.dingtalk;

import io.saasforge.app.auth.external.ExternalLoginUris;

import java.net.URI;

public final class DingtalkSsoUris {
    private DingtalkSsoUris() { }
    public static URI endpoint(URI uri, boolean scan) {
        return ExternalLoginUris.endpoint(uri, scan);
    }
    public static String origin(URI uri) {
        return ExternalLoginUris.origin(uri);
    }
}
