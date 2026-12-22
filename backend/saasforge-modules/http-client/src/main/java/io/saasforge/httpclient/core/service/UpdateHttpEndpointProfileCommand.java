package io.saasforge.httpclient.core.service;

import io.saasforge.httpclient.core.model.HttpAuthenticationBinding;

import io.saasforge.httpclient.core.model.HttpAuthType;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;

public record UpdateHttpEndpointProfileCommand(
        Long appId,
        Long tenantId,
        Long profileId,
        String profileName,
        URI baseUrl,
        List<String> allowedPathPatterns,
        Set<String> allowedMethods,
        Set<String> allowedHeaderNames,
        boolean allowPrivateNetwork,
        HttpAuthType authType,
        HttpAuthenticationBinding authentication,
        Duration timeout, Long versionNo, Long actorId
) {
}
