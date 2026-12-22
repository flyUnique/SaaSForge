package io.saasforge.httpclient.port;

import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.core.model.HttpEndpointProfilePage;
import io.saasforge.httpclient.core.model.HttpEndpointProfilePageQuery;

import java.util.List;
import java.util.Optional;

public interface HttpEndpointProfileRepository {

    void insert(HttpEndpointProfile profile);

    boolean updateIfVersionMatches(HttpEndpointProfile profile, long expectedVersionNo);

    Optional<HttpEndpointProfile> findById(Long appId, Long tenantId, Long profileId);
    Optional<HttpEndpointProfile> findByIdForUpdate(Long appId, Long tenantId, Long profileId);

    Optional<HttpEndpointProfile> findByCode(Long appId, Long tenantId, String profileCode);

    List<HttpEndpointProfile> findActive(Long appId, Long tenantId);

    HttpEndpointProfilePage page(HttpEndpointProfilePageQuery query);
}
