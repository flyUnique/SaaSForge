package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportNativePublicationMapper;
import io.saasforge.reporting.application.port.ReportNativePublicationRepository;
import io.saasforge.reporting.application.release.ReportNativePublication;
import io.saasforge.reporting.application.release.ReportNativeWithdrawal;
import io.saasforge.reporting.application.compilation.ReportDependencySelections;
import java.util.Comparator;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import javax.sql.DataSource;
import java.util.Objects;
import java.util.Optional;

public final class MybatisReportNativePublicationRepository implements ReportNativePublicationRepository {
    private final ReportNativePublicationMapper mapper;
    private final DataSource dataSource;
    public MybatisReportNativePublicationRepository(ReportNativePublicationMapper mapper, DataSource dataSource) {
        this.mapper = Objects.requireNonNull(mapper);
        this.dataSource = Objects.requireNonNull(dataSource);
    }
    public void record(ReportNativePublication publication, ReportDependencySelections selections) {
        requireTransaction();
        Objects.requireNonNull(selections, "selections");
        if (mapper.insert(Objects.requireNonNull(publication)) != 1) throw new IllegalStateException("REPORT_NATIVE_PUBLICATION_CONFLICT");
        selections.selections().entrySet().stream().sorted(Comparator
                .comparing((Map.Entry<ReportDependencySelections.Reference, ReportDependencySelections.Selection> value) -> value.getKey().type())
                .thenComparing(value -> value.getKey().versionId())).forEach(value -> {
                    if (mapper.insertSelection(publication.appId(), publication.versionId(), value.getKey().type(),
                            value.getKey().versionId(), value.getValue()) != 1) {
                        throw new IllegalStateException("REPORT_NATIVE_SELECTION_CONFLICT");
                    }
                });
    }
    public Optional<ReportNativePublication> find(Long appId, Long versionId) {
        if (appId == null || appId <= 0 || versionId == null || versionId <= 0) throw new IllegalArgumentException("positive App and version required");
        return Optional.ofNullable(mapper.find(appId, versionId));
    }
    public Optional<ReportDependencySelections> findSelections(Long appId, Long versionId) {
        return find(appId, versionId).map(publication -> new ReportDependencySelections(mapper.findSelections(appId, versionId)
                .stream().collect(Collectors.toMap(value -> new ReportDependencySelections.Reference(value.dependencyType(),
                        value.dependencyVersionId()), value -> value.selection()))));
    }
    public void recordWithdrawal(ReportNativeWithdrawal withdrawal) {
        requireTransaction();
        if (mapper.insertWithdrawal(Objects.requireNonNull(withdrawal)) != 1) throw new IllegalStateException("REPORT_NATIVE_WITHDRAWAL_CONFLICT");
    }
    private void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.hasResource(dataSource)) {
            throw new IllegalStateException("REPORT_NATIVE_TRANSACTION_REQUIRED");
        }
    }
}
