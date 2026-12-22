package io.saasforge.sharelink.application;

import java.util.List;

public record ResourceShareLinkPage(
        List<ResourceShareLinkView> items,
        long total
) {
}
