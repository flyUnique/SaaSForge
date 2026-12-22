package io.saasforge.dataexchange.application.release;

import com.fasterxml.jackson.annotation.JsonIgnore;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;

import java.time.Instant;
import java.util.Objects;

/** Immutable technical selection of an actual published version; it never manufactures a seal or review. */
public record ExchangeReuseSelection(ExchangePreparationInput input, ExchangePublishedSelection selection,
        ExchangeInstallationFinalizer.Head head, VersionAudit originAudit, ExchangeCandidateBindings.DataSourceTarget configurationTemplate,
        @JsonSerialize(using = ToStringSerializer.class) Long selectedBy, Instant selectedAt) {
    public ExchangeReuseSelection {
        Objects.requireNonNull(input); Objects.requireNonNull(selection); Objects.requireNonNull(head);
        Objects.requireNonNull(originAudit).requireStatus(ExchangeVersionStatus.PUBLISHED);
        var ref = input.ref();
        if (!ref.owner().equals(selection.owner()) || ref.type() != selection.type()
                || !ref.resourceId().equals(selection.resourceId()) || !ref.versionId().equals(selection.versionId())
                || (ref.type() == ExchangeResourceType.DATA_SOURCE) != (configurationTemplate != null)
                || configurationTemplate != null && configurationTemplate.candidate() != null)
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_REUSE_SUBJECT_INVALID");
        ExchangeCandidateRef.positive(selectedBy, "selectedBy");
        Objects.requireNonNull(selectedAt);
    }

    @JsonIgnore
    public ExchangeCandidateRef ref() { return input.ref(); }

    @JsonIgnore
    public String subjectDigest() {
        return ExchangeContentDigest.sha256("exchange-installation-reuse-v1", input.preparationKey(), input.inputDigest(),
                selection.contentDigest(), selection.nativeStateDigest(), head.parentDigest(), head.openVersionsDigest(),
                head.currentPublishedVersionId(), head.enabled(), head.codeOwned(), originAudit,
                selection.dataSource() == null ? null : selection.dataSource().digest(),
                selection.query() == null ? null : selection.query().digest(),
                selection.workbook() == null ? null : selection.workbook().digest(),
                selection.handler() == null ? null : selection.handler().digest(),
                configurationTemplate == null ? null : configurationTemplate.digest());
    }
}
