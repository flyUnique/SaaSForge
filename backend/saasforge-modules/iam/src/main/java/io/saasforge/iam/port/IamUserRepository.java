package io.saasforge.iam.port;

import io.saasforge.iam.core.user.IamUser;

import java.util.Optional;

public interface IamUserRepository {

    void insert(IamUser user);

    /** Checks the expected persisted version and preserves creation facts. */
    boolean update(IamUser user, long expectedVersion);

    Optional<IamUser> findById(Long userId);

    Optional<IamUser> findByAccount(String account);

    IamUserSearchPage pageActive(String keyword, long offset, int limit);
}
