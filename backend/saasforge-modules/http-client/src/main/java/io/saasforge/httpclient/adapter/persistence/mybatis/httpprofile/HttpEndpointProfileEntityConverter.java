package io.saasforge.httpclient.adapter.persistence.mybatis.httpprofile;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.httpclient.adapter.persistence.mybatis.HttpProfileJsonSupport;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpAuthenticationBinding;
import io.saasforge.httpclient.core.model.HttpAuthOptions;
import tools.jackson.core.type.TypeReference;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.core.model.HttpEndpointProfileStatus;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;

public final class HttpEndpointProfileEntityConverter {

    private final HttpProfileJsonSupport json;

    public HttpEndpointProfileEntityConverter(ObjectMapper objectMapper) {
        this.json = new HttpProfileJsonSupport(objectMapper);
    }

    public HttpEndpointProfileEntity toEntity(HttpEndpointProfile profile) {
        HttpEndpointProfileEntity entity = new HttpEndpointProfileEntity();
        entity.setId(profile.id());
        entity.setAppId(profile.appId());
        entity.setTenantId(profile.tenantId());
        entity.setProfileCode(profile.profileCode());
        entity.setProfileName(profile.profileName());
        entity.setBaseUrl(profile.baseUrl().toString());
        entity.setAllowedPathPatterns(json.writeJson(profile.allowedPathPatterns()));
        entity.setAllowedMethods(json.writeJson(profile.allowedMethods()));
        entity.setAllowedHeaderNames(json.writeJson(profile.allowedHeaderNames()));
        entity.setAllowPrivateNetwork(profile.allowPrivateNetwork());
        entity.setAuthType(profile.authType().name());
        entity.setCredentialBindingId(profile.authentication().credentialBindingId());
        entity.setTlsBindingId(profile.authentication().tlsBindingId());
        entity.setAuthOptions(json.writeJson(profile.authentication().options()));
        entity.setTimeoutSeconds(Math.toIntExact(profile.timeout().toSeconds()));
        entity.setStatus(profile.status().name());
        entity.setCreatedAt(profile.createdAt());
        entity.setUpdatedAt(profile.updatedAt());
        entity.setVersionNo(profile.versionNo());
        entity.setCreatedBy(profile.createdBy());
        entity.setUpdatedBy(profile.updatedBy());
        return entity;
    }

    public HttpEndpointProfile toDomain(HttpEndpointProfileEntity entity) {
        return HttpEndpointProfile.rehydrate(
                entity.getId(),
                entity.getAppId(),
                entity.getTenantId(),
                entity.getProfileCode(),
                entity.getProfileName(),
                URI.create(entity.getBaseUrl()),
                json.readJson(entity.getAllowedPathPatterns(), HttpProfileJsonSupport.STRING_LIST_TYPE, List.of()),
                json.readJson(entity.getAllowedMethods(), HttpProfileJsonSupport.STRING_SET_TYPE, Set.of()),
                json.readJson(entity.getAllowedHeaderNames(), HttpProfileJsonSupport.STRING_SET_TYPE, Set.of()),
                entity.isAllowPrivateNetwork(),
                HttpAuthType.valueOf(entity.getAuthType()),
                new HttpAuthenticationBinding(entity.getCredentialBindingId(), entity.getTlsBindingId(),
                        json.readJson(entity.getAuthOptions(), new TypeReference<HttpAuthOptions>() { }, HttpAuthOptions.empty())),
                Duration.ofSeconds(entity.getTimeoutSeconds()),
                HttpEndpointProfileStatus.valueOf(entity.getStatus()),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getVersionNo(), entity.getCreatedBy(), entity.getUpdatedBy()
        );
    }
}
