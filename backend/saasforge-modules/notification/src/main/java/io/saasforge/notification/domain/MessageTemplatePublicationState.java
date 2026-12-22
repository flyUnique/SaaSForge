package io.saasforge.notification.domain;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Exact native rows and all channel selections; no synthetic single published-version pointer. */
public record MessageTemplatePublicationState(@JsonSerialize(using = ToStringSerializer.class) Long identityId,
        Row latest, List<Row> ownedActiveRows, Projection projection) {
    public MessageTemplatePublicationState {
        ownedActiveRows = List.copyOf(ownedActiveRows); Objects.requireNonNull(projection);
        if ((identityId == null) != (latest == null) || identityId != null && identityId <= 0) throw new IllegalArgumentException("Invalid native template identity");
    }
    public record Row(@JsonSerialize(using = ToStringSerializer.class) Long id, int businessVersion, long versionNo, MessageTemplateStatus status) {
        public Row { if (id == null || id <= 0 || businessVersion < 1 || versionNo < 0 || status == null) throw new IllegalArgumentException("Invalid native template row"); }
        public static Row of(MessageTemplate value) { return new Row(value.id(), value.version(), value.versionNo(), value.status()); }
    }
    public record Selection(NativeMetadataOwner owner, Row row, String contentDigest) {
        public Selection { Objects.requireNonNull(owner); Objects.requireNonNull(row); if (row.status() != MessageTemplateStatus.PUBLISHED
                || contentDigest == null || !contentDigest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid channel selection"); }
    }
    public record Projection(List<Row> authorDrafts, Map<MessageChannel, Selection> selections) {
        public Projection {
            authorDrafts = List.copyOf(authorDrafts); selections = Map.copyOf(selections);
            if (authorDrafts.stream().anyMatch(value -> value.status() != MessageTemplateStatus.DRAFT)) throw new IllegalArgumentException("Invalid author selection");
        }
    }
}
