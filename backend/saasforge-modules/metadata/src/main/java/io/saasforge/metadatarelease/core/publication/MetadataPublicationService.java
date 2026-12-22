package io.saasforge.metadatarelease.core.publication;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataAccess;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.State;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import java.util.UUID;
import io.saasforge.security.SecurityContext;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Coordinates exact-version commands without imposing a transaction around external native validation. */
public final class MetadataPublicationService {
    private final MetadataRevisionReader reader;
    private final Map<String, MetadataPublicationProvider> providers;

    public MetadataPublicationService(MetadataRevisionReader reader, Collection<MetadataPublicationProvider> providers) {
        this.reader = Objects.requireNonNull(reader, "reader");
        Map<String, MetadataPublicationProvider> indexed = new HashMap<>();
        for (var provider : Objects.requireNonNull(providers, "providers")) {
            String type = Objects.requireNonNull(provider, "provider").resourceType();
            if (type == null || !type.matches("[A-Z][A-Z0-9_]{0,63}")) {
                throw new IllegalArgumentException("Invalid publication resource type");
            }
            if (indexed.putIfAbsent(type, provider) != null) {
                throw new IllegalArgumentException("Duplicate metadata publication provider: " + type);
            }
        }
        this.providers = Map.copyOf(indexed);
    }

    public State state(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        MetadataAccess.requireContext(context, identity);
        var provider = provider(identity);
        var revision = revision(context, identity, revisionId);
        return new State(revision.id(), revision.contentRevision(), provider.actions(context, revision));
    }

    public State execute(SecurityContext context, MetadataIdentity identity, Long revisionId,
                         Action action, String expectedContentRevision, String reason) {
        MetadataAccess.requireContext(context, identity);
        if (action == null || expectedContentRevision == null || expectedContentRevision.isBlank()
                || expectedContentRevision.length() > 2048 || reason == null || reason.isBlank()
                || reason.strip().length() > 1000) {
            throw error(ErrorType.BAD_REQUEST, "METADATA_PUBLICATION_REQUEST_INVALID", "请选择发布动作、精确内容修订并填写操作原因");
        }
        var provider = provider(identity);
        var expected = revision(context, identity, revisionId);
        if (!expectedContentRevision.equals(expected.contentRevision())) {
            throw error(ErrorType.CONFLICT, "METADATA_PUBLICATION_CONTENT_CHANGED", "版本内容已变化，请刷新后重新确认");
        }
        var state = new State(expected.id(), expected.contentRevision(), provider.actions(context, expected));
        Capability capability = state.actions().stream().filter(item -> item.action() == action).findFirst()
                .orElseThrow(() -> error(ErrorType.BAD_REQUEST, "METADATA_PUBLICATION_ACTION_UNSUPPORTED", "当前资源不支持此发布动作"));
        if (!capability.available()) {
            throw error(ErrorType.CONFLICT, "METADATA_PUBLICATION_ACTION_UNAVAILABLE", capability.reason());
        }
        String operationId = UUID.randomUUID().toString();
        Long resultId = provider.execute(context, expected, action, reason.strip());
        try {
            return state(context, identity, resultId);
        } catch (RuntimeException failure) {
            throw completedFailure("METADATA_PUBLICATION_RESULT_STATE_UNAVAILABLE", "发布调用已完成，但状态读取失败；请刷新核对状态，勿直接重试", operationId, resultId, failure);
        }
    }

    private static ApplicationException completedFailure(String code, String message, String operationId, Long resultId, RuntimeException failure) {
        var details = new HashMap<String, Object>();
        details.put("operationId", operationId);
        details.put("nativeCallSucceeded", true);
        details.put("actionMayHaveCommitted", true);
        if (resultId != null) details.put("resultRevisionId", resultId);
        var exception = new ApplicationException(ErrorType.INTERNAL, code, message, details);
        exception.addSuppressed(failure);
        return exception;
    }

    private MetadataRevision revision(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        if (revisionId == null || revisionId <= 0) {
            throw error(ErrorType.BAD_REQUEST, "METADATA_PUBLICATION_VERSION_INVALID", "请选择有效的元数据版本");
        }
        var revision = reader.get(context, identity, revisionId);
        if (revision == null || !identity.equals(revision.identity()) || !revisionId.equals(revision.id())) {
            throw error(ErrorType.FORBIDDEN, "METADATA_PUBLICATION_IDENTITY_MISMATCH", "元数据版本归属不匹配");
        }
        return revision;
    }

    private MetadataPublicationProvider provider(MetadataIdentity identity) {
        var provider = providers.get(identity.resourceType());
        if (provider == null) {
            throw error(ErrorType.NOT_FOUND, "METADATA_PUBLICATION_UNAVAILABLE", "该元数据类型未配置发布能力");
        }
        return provider;
    }

    private static ApplicationException error(ErrorType type, String code, String message) {
        return new ApplicationException(type, code, message);
    }
}
