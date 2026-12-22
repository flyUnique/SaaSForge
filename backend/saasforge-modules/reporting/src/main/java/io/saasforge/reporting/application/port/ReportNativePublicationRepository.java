package io.saasforge.reporting.application.port;

import io.saasforge.reporting.application.release.ReportNativePublication;
import io.saasforge.reporting.application.release.ReportNativeWithdrawal;
import io.saasforge.reporting.application.compilation.ReportDependencySelections;
import java.util.Optional;

public interface ReportNativePublicationRepository {
    void record(ReportNativePublication publication, ReportDependencySelections selections);
    Optional<ReportNativePublication> find(Long appId, Long versionId);
    Optional<ReportDependencySelections> findSelections(Long appId, Long versionId);
    void recordWithdrawal(ReportNativeWithdrawal withdrawal);
}
