package io.saasforge.externalautomation.port;

import io.saasforge.externalautomation.core.ExternalSiteAccount;

import java.util.List;
import java.util.Optional;

public interface ExternalSiteAccountRepository {

    void save(ExternalSiteAccount account);

    Optional<ExternalSiteAccount> findById(Long appId, Long tenantId, Long accountId);

    Optional<ExternalSiteAccount> findForUpdate(Long appId, Long tenantId, Long accountId);

    ExternalSiteAccountPage findPage(Long appId, Long tenantId, ExternalSiteAccountFilter filter, int offset, int limit);

    boolean deleteById(Long appId, Long tenantId, Long accountId);

    record ExternalSiteAccountPage(List<ExternalSiteAccount> records, long total) {
        public ExternalSiteAccountPage {
            records = List.copyOf(records);
        }
    }
}
