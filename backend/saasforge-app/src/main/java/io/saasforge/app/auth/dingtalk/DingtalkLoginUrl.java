package io.saasforge.app.auth.dingtalk;

import io.saasforge.common.http.UriQueryParameters;

import java.net.URI;
import java.util.Set;

/** The existing company scan link carries its app, channel and controlled application entry. */
public record DingtalkLoginUrl(URI scanPage, URI applicationBase, String channel, String externalAppId) {
    public static DingtalkLoginUrl parse(URI configured) {
        try {
            var query = UriQueryParameters.singleValues(configured);
            if (!query.keySet().equals(Set.of("url", "channel", "appid"))
                    || query.values().stream().anyMatch(String::isBlank)) {
                throw new IllegalArgumentException();
            }
            String value = configured.toASCIIString();
            int fragment = value.indexOf('#');
            String scan = value.substring(0, value.indexOf('?')) + (fragment < 0 ? "" : value.substring(fragment));
            URI scanPage = DingtalkSsoUris.endpoint(URI.create(scan), true);
            URI entry = DingtalkSsoUris.endpoint(URI.create(query.get("url")), false);
            if (!entry.getPath().endsWith("/")) {
                throw new IllegalArgumentException();
            }
            return new DingtalkLoginUrl(scanPage, entry, query.get("channel"), query.get("appid"));
        } catch (RuntimeException rejected) {
            throw new IllegalArgumentException("Company login URL requires unique url/channel/appid parameters and a trusted application entry ending in /");
        }
    }
}
