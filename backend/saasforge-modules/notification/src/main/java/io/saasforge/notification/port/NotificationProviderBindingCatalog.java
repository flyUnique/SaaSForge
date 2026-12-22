package io.saasforge.notification.port;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Authorized references to providers which the native notification runtime can actually use. */
public interface NotificationProviderBindingCatalog {
    Optional<Definition> findExact(SecurityContext access, NativeMetadataOwner resourceOwner, MessageChannel channel,
            NativeMetadataOwner providerOwner, String code, String version);
    CandidatePage candidates(SecurityContext access, NativeMetadataOwner resourceOwner, MessageChannel channel, int offset, int limit, String search);

    /** Resolves the current group and its rule-binding evidence by exact scoped business key. */
    default Optional<DingTalkGroupDefinition> findCurrentDingTalkGroup(SecurityContext access, NativeMetadataOwner owner, String code) {
        return Optional.empty();
    }

    record DingTalkGroupDefinition(Definition definition, String accountName) { }

    record Definition(NativeMetadataOwner owner, MessageChannel channel, String code, String version,
                      String configurationRevision, Set<MessageContentFormat> supportedFormats, Set<SmsProviderSendMode> supportedSendModes) {
        public Definition {
            Objects.requireNonNull(owner, "owner must not be null");
            Objects.requireNonNull(channel, "channel must not be null");
            code = text(code); version = text(version);
            if (configurationRevision == null || !configurationRevision.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("MESSAGE_PROVIDER_REVISION_INVALID");
            supportedFormats = Set.copyOf(supportedFormats);
            supportedSendModes = Set.copyOf(supportedSendModes);
            if (supportedFormats.isEmpty() || (channel == MessageChannel.SMS) != !supportedSendModes.isEmpty())
                throw new IllegalArgumentException("MESSAGE_PROVIDER_CONTRACT_INVALID");
        }
        private static String text(String value) {
            if (value == null || value.isBlank() || !value.equals(value.trim()) || value.length() > 256
                    || value.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("MESSAGE_PROVIDER_REFERENCE_INVALID");
            return value;
        }
    }
    record CandidatePage(List<Definition> items, Integer nextOffset) {
        public CandidatePage {
            items = List.copyOf(items);
            if (items.size() > 100 || (nextOffset != null && nextOffset <= 0)) throw new IllegalArgumentException("MESSAGE_PROVIDER_PAGE_INVALID");
        }
    }
}
