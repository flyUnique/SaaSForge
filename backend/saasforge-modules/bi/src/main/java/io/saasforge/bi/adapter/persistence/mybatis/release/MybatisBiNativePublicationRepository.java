package io.saasforge.bi.adapter.persistence.mybatis.release;

import io.saasforge.bi.adapter.persistence.mybatis.BiRepositoryTransactionGuard;
import io.saasforge.bi.application.port.BiNativePublicationRepository;
import io.saasforge.bi.application.release.BiNativePublication;
import io.saasforge.bi.application.release.BiNativeWithdrawal;
import io.saasforge.bi.application.release.BiPublicationKind;
import io.saasforge.bi.domain.version.BiContractSupport;

import javax.sql.DataSource;
import java.util.Objects;
import java.util.Optional;

public final class MybatisBiNativePublicationRepository implements BiNativePublicationRepository {
    private final BiNativePublicationMapper mapper;
    private final BiRepositoryTransactionGuard transactionGuard;

    public MybatisBiNativePublicationRepository(BiNativePublicationMapper mapper, DataSource dataSource) {
        this.mapper = Objects.requireNonNull(mapper);
        transactionGuard = new BiRepositoryTransactionGuard(dataSource);
    }

    public void record(BiNativePublication publication) {
        transactionGuard.requireActive();
        if (mapper.insert(Objects.requireNonNull(publication)) != 1) throw new IllegalStateException("BI_NATIVE_PUBLICATION_CONFLICT");
    }

    public Optional<BiNativePublication> find(Long appId, BiPublicationKind kind, Long versionId) {
        BiContractSupport.requirePositive(appId, "appId");
        BiContractSupport.requirePositive(versionId, "versionId");
        return Optional.ofNullable(mapper.find(appId, Objects.requireNonNull(kind), versionId));
    }

    public void recordWithdrawal(BiNativeWithdrawal withdrawal) {
        transactionGuard.requireActive();
        if (mapper.insertWithdrawal(Objects.requireNonNull(withdrawal)) != 1) throw new IllegalStateException("BI_NATIVE_WITHDRAWAL_CONFLICT");
    }
}
