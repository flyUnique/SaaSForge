package io.saasforge.app.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.saasforge.agent.core.session.AgentSessionConflictException;

import io.agentscope.core.state.AgentState;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

class AgentScopeLeaseConcurrencyTest extends AgentScopePersistenceFixture {
    @Autowired PlatformTransactionManager transactions;

    @Test
    void expirationInsideTheAcceptanceTransactionRollsBackAllWrites() {
        var l = session();
        var s = store(l);
        var key = l.key();
        s.save(key.userKey(), key.sessionKey(), "agent_state", state("before"));
        assertThatThrownBy(
                        () ->
                                leases.withActiveLease(
                                        l,
                                        () -> {
                                            s.save(
                                                    key.userKey(),
                                                    key.sessionKey(),
                                                    "agent_state",
                                                    state("uncommitted"));
                                            expire(l);
                                            return null;
                                        }))
                .isInstanceOf(AgentSessionConflictException.class);
        assertThat(
                        text(
                                s.get(
                                                key.userKey(),
                                                key.sessionKey(),
                                                "agent_state",
                                                AgentState.class)
                                        .orElseThrow()))
                .isEqualTo("before");
    }

    @Test
    void twoConnectionsCompetingFromSameVersionAcceptOnlyOneWriter() throws Exception {
        var l = session();
        var s = store(l);
        var key = l.key();
        s.save(key.userKey(), key.sessionKey(), "agent_state", state("zero"));
        var barrier = new CyclicBarrier(2);
        Set<Integer> pids = ConcurrentHashMap.newKeySet();
        Callable<Boolean> write =
                () -> {
                    long version =
                            store(l).getVersioned(
                                            key.userKey(),
                                            key.sessionKey(),
                                            "agent_state",
                                            AgentState.class)
                                    .version();
                    try {
                        return new TransactionTemplate(transactions)
                                .execute(
                                        status -> {
                                            pids.add(
                                                    jdbc.queryForObject(
                                                            "select pg_backend_pid()",
                                                            Integer.class));
                                            try {
                                                barrier.await(10, TimeUnit.SECONDS);
                                            } catch (Exception ex) {
                                                throw new IllegalStateException(ex);
                                            }
                                            store(l).saveIfVersion(
                                                            key.userKey(),
                                                            key.sessionKey(),
                                                            "agent_state",
                                                            state("winner"),
                                                            version);
                                            return true;
                                        });
                    } catch (AgentSessionConflictException conflict) {
                        return false;
                    }
                };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var results = executor.invokeAll(List.of(write, write));
            assertThat(List.of(results.get(0).get(), results.get(1).get()))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(pids).hasSize(2);
        assertThat(
                        s.getVersioned(
                                        key.userKey(),
                                        key.sessionKey(),
                                        "agent_state",
                                        AgentState.class)
                                .version())
                .isEqualTo(2);
    }

    @Test
    void pausedWorkerOnAnotherConnectionCannotResumeAfterTakeover() throws Exception {
        var old = session();
        var key = old.key();
        var started = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var stale =
                    executor.submit(
                            () -> {
                                try {
                                    return new TransactionTemplate(transactions)
                                            .execute(
                                                    status -> {
                                                        jdbc.queryForObject(
                                                                "select pg_backend_pid()",
                                                                Integer.class);
                                                        started.countDown();
                                                        try {
                                                            if (!resume.await(10, TimeUnit.SECONDS))
                                                                throw new IllegalStateException(
                                                                        "test barrier timed out");
                                                        } catch (InterruptedException ex) {
                                                            Thread.currentThread().interrupt();
                                                            throw new IllegalStateException(ex);
                                                        }
                                                        store(old)
                                                                .save(
                                                                        key.userKey(),
                                                                        key.sessionKey(),
                                                                        "agent_state",
                                                                        state("stale"));
                                                        return true;
                                                    });
                                } catch (AgentSessionConflictException conflict) {
                                    return false;
                                }
                            });
            try {
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                expire(old);
                var next = leases.claim(key, old.runId(), old.asyncJobId(), TTL).orElseThrow();
                store(next).save(key.userKey(), key.sessionKey(), "agent_state", state("accepted"));
                resume.countDown();
                assertThat(stale.get(10, TimeUnit.SECONDS)).isFalse();
                assertThat(
                                text(
                                        store(next)
                                                .get(
                                                        key.userKey(),
                                                        key.sessionKey(),
                                                        "agent_state",
                                                        AgentState.class)
                                                .orElseThrow()))
                        .isEqualTo("accepted");
            } finally {
                resume.countDown();
            }
        }
    }

    @Test
    void expiredWorkerCannotWriteRenewDeleteOrReleaseSuccessorLease() {
        var old = session();
        var key = old.key();
        var oldStore = store(old);
        oldStore.save(key.userKey(), key.sessionKey(), "agent_state", state("before"));
        assertThat(leases.claim(key, old.runId(), old.asyncJobId(), TTL)).isEmpty();
        expire(old);
        var next = leases.claim(key, old.runId(), old.asyncJobId(), TTL).orElseThrow();
        assertThat(next.fence()).isGreaterThan(old.fence());
        assertThatThrownBy(
                        () ->
                                oldStore.save(
                                        key.userKey(),
                                        key.sessionKey(),
                                        "agent_state",
                                        state("stale")))
                .isInstanceOf(AgentSessionConflictException.class);
        assertThatThrownBy(() -> oldStore.delete(key.userKey(), key.sessionKey()))
                .isInstanceOf(AgentSessionConflictException.class);
        assertThatThrownBy(() -> leases.renew(old, TTL))
                .isInstanceOf(AgentSessionConflictException.class);
        leases.release(old);
        leases.requireActive(next);
        assertThat(
                        text(
                                store(next)
                                        .get(
                                                key.userKey(),
                                                key.sessionKey(),
                                                "agent_state",
                                                AgentState.class)
                                        .orElseThrow()))
                .isEqualTo("before");
    }
}
