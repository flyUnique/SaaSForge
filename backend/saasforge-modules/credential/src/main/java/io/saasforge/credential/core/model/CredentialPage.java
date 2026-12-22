package io.saasforge.credential.core.model;

import java.util.List;

public record CredentialPage(List<CredentialRecord> items, long total, int pageNo, int pageSize) {
    public CredentialPage { items = List.copyOf(items); }
}
