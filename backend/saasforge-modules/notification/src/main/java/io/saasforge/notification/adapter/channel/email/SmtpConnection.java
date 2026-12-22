package io.saasforge.notification.adapter.channel.email;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;

import java.net.IDN;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Locale;

/** The actual configured server and its authentication policy, with no material. */
public record SmtpConnection(Long id, long revision, MetadataOwner owner, String providerCode, String host, int port,
        Tls tls, Duration connectionTimeout, Duration readTimeout, Duration writeTimeout) {

    public enum Tls { IMPLICIT, STARTTLS, LOOPBACK_CLEAR }

    public static SmtpConnection from(EmailChannelProperties properties) {
        var scope = properties.getOwnerScope();
        Long appId = properties.getOwnerAppId();
        Long id = properties.getConnectionId();
        long revision = properties.getConnectionRevision();
        String host = canonicalHost(properties.getHost());
        String provider = properties.getProviderCode();
        if (scope != MetadataScope.APP && scope != MetadataScope.GLOBAL || id == null || id <= 0 || revision <= 0
                || provider == null || provider.isBlank() || provider.length() > 60 || !provider.equals(provider.trim())
                || provider.chars().anyMatch(Character::isISOControl)
                || properties.getPort() < 1 || properties.getPort() > 65535
                || properties.isSslEnabled() && properties.isStartTlsEnabled()) {
            throw new IllegalArgumentException("SMTP_CONNECTION_CONFIGURATION_INVALID");
        }
        Tls tls = properties.isSslEnabled() ? Tls.IMPLICIT
                : properties.isStartTlsEnabled() ? Tls.STARTTLS : Tls.LOOPBACK_CLEAR;
        if (tls == Tls.LOOPBACK_CLEAR && !"127.0.0.1".equals(host) && !"0:0:0:0:0:0:0:1".equals(host)) {
            throw new IllegalArgumentException("SMTP_AUTHENTICATION_TLS_REQUIRED");
        }
        return new SmtpConnection(id, revision, new MetadataOwner(scope, appId, null), provider, host, properties.getPort(), tls,
                properties.getConnectionTimeout(), properties.getReadTimeout(), properties.getWriteTimeout());
    }

    private static String canonicalHost(String host) {
        if (host == null || host.isBlank() || !host.equals(host.trim())) {
            throw new IllegalArgumentException("SMTP_HOST_INVALID");
        }
        if (host.indexOf(':') >= 0) {
            try {
                if (host.indexOf('%') < 0 && InetAddress.getByName(host) instanceof Inet6Address address) {
                    return address.getHostAddress();
                }
            } catch (UnknownHostException invalid) {
                throw new IllegalArgumentException("SMTP_HOST_INVALID");
            }
            throw new IllegalArgumentException("SMTP_HOST_INVALID");
        }
        String dnsName = host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
        if (dnsName.isEmpty()) throw new IllegalArgumentException("SMTP_HOST_INVALID");
        return IDN.toASCII(dnsName, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
    }
}
