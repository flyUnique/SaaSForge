package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.directory.AgentDirectories.DirectoryItem;
import io.saasforge.agent.core.directory.AgentDirectories.Target;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleDependency;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleReceipt;
import io.saasforge.agent.core.directory.AgentLifecycle.Subject;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleVersion;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository.Key;

import java.util.List;
import java.util.Optional;

public interface AgentLifecycleRepository {
    record Record(LifecycleReceipt receipt, String hash) { }
    record Fact(Key key, Record operation, DirectoryItem directory, String reason, String traceId) { }
    record Visibility(Long tenantId, Long actorId, boolean definitions, boolean capabilities, boolean skills,
                      boolean runs, boolean approvals, boolean policies, boolean installations) { }
    record Page(boolean blocked, boolean hidden, long total, long blocking, long inFlight, List<LifecycleDependency> items) { }
    enum Transition { APPLIED, BLOCKED, STALE }

    List<LifecycleVersion> versions(Target target, long afterId, int limit);
    Optional<LifecycleVersion> version(Target target, Long versionId, boolean lock);
    Page impact(Subject subject, DirectoryItem directory, Visibility visibility, int pageNo, int pageSize);
    Optional<Record> operation(Key key);
    /** Check references, change the locked row and append the full evidence as a single operation. */
    Transition transition(Fact fact);
}
