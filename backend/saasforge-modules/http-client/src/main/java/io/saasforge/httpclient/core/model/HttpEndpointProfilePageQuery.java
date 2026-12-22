package io.saasforge.httpclient.core.model;

public record HttpEndpointProfilePageQuery(
        Long appId,
        Long tenantId,
        HttpEndpointProfileStatus status,
        String keyword,
        int pageNo,
        int pageSize
) {

    public HttpEndpointProfilePageQuery {
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be positive");
        }
        if (pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("pageSize must be between 1 and 100");
        }
    }
}
