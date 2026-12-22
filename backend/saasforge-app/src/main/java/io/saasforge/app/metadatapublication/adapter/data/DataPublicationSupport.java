package io.saasforge.app.metadatapublication.adapter.data;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataAccess;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;
import java.util.Set;

final class DataPublicationSupport {
    private DataPublicationSupport() { }

    static void requireIdentity(SecurityContext context, MetadataRevision revision, String type, Set<MetadataScope> scopes) {
        MetadataAccess.requireContext(context, revision.identity());
        if (!type.equals(revision.identity().resourceType()) || !scopes.contains(revision.identity().scope())) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "METADATA_PUBLICATION_IDENTITY_MISMATCH", "元数据版本归属不匹配");
        }
    }

    static MetadataRevision refresh(MetadataVersionProvider history, SecurityContext context, MetadataRevision expected) {
        var current = history.get(context, expected.identity(), expected.id());
        if (current == null || !expected.identity().equals(current.identity()) || !expected.id().equals(current.id())) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "METADATA_PUBLICATION_IDENTITY_MISMATCH", "元数据版本归属不匹配");
        }
        if (!Objects.equals(expected.contentRevision(), current.contentRevision())
                || !Objects.equals(expected.lifecycle(), current.lifecycle())) {
            throw changed();
        }
        return current;
    }

    static void requireAction(List<Capability> capabilities, Action action) {
        var capability = capabilities.stream().filter(candidate -> candidate.action() == action).findFirst()
                .orElseThrow(() -> new ApplicationException(ErrorType.BAD_REQUEST,
                        "METADATA_PUBLICATION_ACTION_UNSUPPORTED", "当前资源不支持此发布动作"));
        if (!capability.available()) {
            throw new ApplicationException(ErrorType.FORBIDDEN,
                    "METADATA_PUBLICATION_ACTION_UNAVAILABLE", capability.reason());
        }
    }

    static long rowVersion(MetadataRevision revision) {
        String[] parts = revision.contentRevision().split(":", 3);
        if (parts.length != 3 || !revision.id().toString().equals(parts[0])) throw changed();
        try {
            long value = Long.parseLong(parts[1]);
            if (value < 0) throw changed();
            return value;
        } catch (NumberFormatException failure) {
            throw changed();
        }
    }

    static String exchangeDigest(MetadataRevision revision) {
        String prefix = revision.id() + ":";
        if (!revision.contentRevision().startsWith(prefix) || revision.contentRevision().length() == prefix.length()) {
            throw changed();
        }
        return revision.contentRevision().substring(prefix.length());
    }

    static Long resourceId(MetadataRevision revision) {
        try {
            long value = Long.parseLong(revision.identity().resourceKey());
            if (value <= 0) throw changed();
            return value;
        } catch (NumberFormatException failure) {
            throw changed();
        }
    }

    static ApplicationException changed() {
        return new ApplicationException(ErrorType.CONFLICT, "METADATA_PUBLICATION_CONTENT_CHANGED", "版本内容或状态已变化，请刷新后重新确认");
    }
}
