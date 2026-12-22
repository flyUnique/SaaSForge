package io.saasforge.externalautomation.adapter.lock.redisson;

import io.saasforge.externalautomation.port.ExternalAccountLockRegistry;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

public final class RedissonExternalAccountLockRegistry implements ExternalAccountLockRegistry {

    private static final String KEY_PREFIX = "saasforge:external-account:lock:";

    private final RedissonClient redissonClient;
    private final Duration waitTime;
    private final Duration leaseTime;

    public RedissonExternalAccountLockRegistry(RedissonClient redissonClient) {
        this(redissonClient, Duration.ZERO, Duration.ofMinutes(5));
    }

    public RedissonExternalAccountLockRegistry(RedissonClient redissonClient, Duration waitTime, Duration leaseTime) {
        this.redissonClient = Objects.requireNonNull(redissonClient, "redissonClient must not be null");
        this.waitTime = Objects.requireNonNull(waitTime, "waitTime must not be null");
        this.leaseTime = Objects.requireNonNull(leaseTime, "leaseTime must not be null");
        if (waitTime.isNegative() || leaseTime.isZero() || leaseTime.isNegative()) {
            throw new IllegalArgumentException("external account lock durations are invalid");
        }
    }

    @Override
    public boolean tryLock(Long accountId) {
        try {
            return lock(accountId).tryLock(waitTime.toMillis(), leaseTime.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Override
    public void unlock(Long accountId) {
        RLock lock = lock(accountId);
        if (lock.isHeldByCurrentThread()) {
            lock.unlock();
        }
    }

    private RLock lock(Long accountId) {
        return redissonClient.getLock(KEY_PREFIX + Objects.requireNonNull(accountId, "accountId must not be null"));
    }
}
