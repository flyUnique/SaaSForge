package io.saasforge.iam.port;

import java.util.List;

public record IamTenantCandidatePage(List<IamTenantCandidate> items, long total) {
    public IamTenantCandidatePage {
        items = List.copyOf(items);
    }
}
