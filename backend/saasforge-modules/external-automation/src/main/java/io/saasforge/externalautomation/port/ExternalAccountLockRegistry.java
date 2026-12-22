package io.saasforge.externalautomation.port;

public interface ExternalAccountLockRegistry {

    boolean tryLock(Long accountId);

    void unlock(Long accountId);
}
