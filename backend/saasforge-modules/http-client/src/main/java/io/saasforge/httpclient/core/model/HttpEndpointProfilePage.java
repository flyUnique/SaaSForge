package io.saasforge.httpclient.core.model;

import java.util.List;

public record HttpEndpointProfilePage(
        List<HttpEndpointProfile> items,
        long total,
        int pageNo,
        int pageSize
) {
}
