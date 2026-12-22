package io.saasforge.metadatarelease.core.routing;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import java.util.Map;
import java.util.Set;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Current routing contracts; resource ownership and execution source are independent. */
public final class RouteModels {
    private RouteModels() { }
    public enum ValueType { STRING, NUMBER, BOOLEAN, INSTANT, STRING_SET }
    public enum Operator { EQ, IN, LT, LTE, GT, GTE, CONTAINS }
    public enum Kind { ALL, ANY, PREDICATE }
    public enum Mode { FOLLOW, FIXED }
    public enum Action { READ, SAVE, ACTIVATE, PAUSE, ROLLBACK, WITHDRAW_CANDIDATES, NATIVE_CURRENT }
    public enum Purpose { POLICY, ACTIVATE, EXECUTE }
    public enum Origin { NATIVE, PREPARED }
    public record VersionReference(Origin origin, String version, PreparedArtifact.Reference preparation) {
        public VersionReference {
            Objects.requireNonNull(origin, "origin"); version = RouteChecks.text(version, 200, "version");
            if ((origin == Origin.PREPARED) != (preparation != null)) throw RouteChecks.bad("Explicit version origin and preparation are required");
            if (preparation != null && (preparation.candidate() == null || !version.equals(preparation.candidate().versionId().toString())))
                throw RouteChecks.bad("Prepared version does not match its native candidate");
        }
        public static VersionReference nativeVersion(String version) { return new VersionReference(Origin.NATIVE, version, null); }
    }
    public record HealthPolicy(int windowSeconds, long minimumSamples, int maximumFailureBasisPoints, boolean automaticRollback) {
        public HealthPolicy {
            if (windowSeconds < 1 || windowSeconds > 86400 || minimumSamples < 1 || maximumFailureBasisPoints < 0 || maximumFailureBasisPoints > 10000)
                throw RouteChecks.bad("Invalid health observation policy");
        }
    }
    public record Dimension(String key, String label, ValueType type, List<Operator> operators) {
        public Dimension {
            key = RouteChecks.text(key, 64, "dimension key"); label = RouteChecks.text(label, 100, "dimension label");
            Objects.requireNonNull(type, "type"); operators = RouteChecks.list(operators, 8, "operators");
        }
    }
    public record Descriptor(String resourceType, String label, boolean fixedSupported,
                             List<Dimension> dimensions, List<String> bucketDimensions, Set<MetadataScope> scopes) {
        public Descriptor {
            resourceType = RouteChecks.text(resourceType, 100, "resourceType"); label = RouteChecks.text(label, 100, "label");
            scopes = Set.copyOf(Objects.requireNonNull(scopes, "scopes"));
            if (scopes.isEmpty()) throw RouteChecks.bad("Routing scopes are required");
            dimensions = RouteChecks.list(dimensions, 32, "dimensions"); bucketDimensions = RouteChecks.list(bucketDimensions, 8, "bucketDimensions");
            if (dimensions.stream().map(Dimension::key).distinct().count() != dimensions.size()) throw RouteChecks.bad("Duplicate dimension registration");
            for (String key : bucketDimensions) {
                if (dimensions.stream().noneMatch(d -> d.key().equals(key) && d.type() == ValueType.STRING)) throw RouteChecks.bad("Bucket dimension must be a registered stable string");
            }
        }
    }
    public record Condition(Kind kind, List<Condition> children, String dimension, Operator operator,
                            List<String> values) {
        public Condition {
            Objects.requireNonNull(kind, "kind");
            children = RouteChecks.list(children, 16, "condition children"); values = RouteChecks.list(values, 100000, "condition values");
        }
    }
    public record Candidate(VersionReference reference, int basisPoints) {
        public Candidate {
            Objects.requireNonNull(reference, "reference");
            if (basisPoints < 0 || basisPoints > 10000) throw RouteChecks.bad("Basis points must be between 0 and 10000");
        }
    }
    public record Rule(String key, Condition condition, List<Candidate> candidates) {
        public Rule { key = RouteChecks.text(key, 64, "rule key"); candidates = RouteChecks.list(candidates, 16, "candidates"); }
    }
    public record Policy(VersionReference stableVersion, String bucketDimension, String salt,
                         Condition excluded, List<Rule> rules, HealthPolicy health) {
        public Policy {
            bucketDimension = RouteChecks.text(bucketDimension, 64, "bucketDimension");
            salt = RouteChecks.text(salt, 128, "salt"); rules = RouteChecks.list(rules, 32, "rules");
        }
    }
    public record Dependency(MetadataIdentity identity, String version, String contentRevision, String digest) {
        public Dependency {
            Objects.requireNonNull(identity, "identity"); version = RouteChecks.text(version, 200, "dependency version");
            contentRevision = RouteChecks.text(contentRevision, 200, "dependency contentRevision"); digest = RouteChecks.digest(digest);
        }
    }
    public record ExactVersion(VersionReference reference, String contentRevision, String digest,
                               List<Dependency> dependencies, Map<String, String> admissionRevisions, Map<String, Long> expectedResourceStates) {
        public ExactVersion {
            Objects.requireNonNull(reference, "reference"); contentRevision = RouteChecks.text(contentRevision, 200, "contentRevision");
            digest = RouteChecks.digest(digest); dependencies = RouteChecks.list(dependencies, 1000, "dependencies");
            admissionRevisions = Map.copyOf(Objects.requireNonNull(admissionRevisions, "admissionRevisions"));
            expectedResourceStates = Map.copyOf(Objects.requireNonNull(expectedResourceStates, "expectedResourceStates"));
        }
        public boolean sameContent(ExactVersion other) {
            return other != null && reference.equals(other.reference) && contentRevision.equals(other.contentRevision)
                    && digest.equals(other.digest) && dependencies.equals(other.dependencies) && admissionRevisions.equals(other.admissionRevisions);
        }
        public String version() { return reference.version(); }
    }
    public record Revision(long revision, Action action, Policy policy, Long changedBy,
                           Instant changedAt, String reason, List<ExactVersion> versions, String executionReference) { }
    public record State(Long id, MetadataIdentity identity, String environmentCode, long currentRevision,
                        Long activeRevision, long versionNo, boolean paused, Revision current, Revision active) { }
    public record View(Descriptor descriptor, State policy) { }
    public record Decision(MetadataIdentity identity, ExactVersion version, Long policyRevision, Mode mode,
                           String ruleKey, String reason, Integer bucket) { }
    public record Selection(VersionReference reference, String ruleKey, String reason, Integer bucket) { }
    public record Binding(Long id, Long sourceAppId, Long tenantId, String environmentCode, String idempotencyKey,
                          String requestFingerprint, String requestedByType, Long requestedBy,
                          Decision decision, Instant boundAt) { }
}
