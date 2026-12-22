package io.saasforge.retention.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.port.RetentionCleanupContributor;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Set;

class RetentionPolicyRegistryTest {

    @Test
    void sortsContributorsByOrderThenTargetAndUsesOwnerAge() {
        DataRetentionProperties properties = new DataRetentionProperties();
        RetentionPolicyRegistry registry = new RetentionPolicyRegistry(
                List.of(contributor("z-target", 20), contributor("a-target", 20), contributor("first", 10)),
                properties
        );

        assertThat(registry.all()).extracting(RetentionCleanupContributor::targetCode)
                .containsExactly("first", "a-target", "z-target");
        assertThat(registry.policy("z-target").defaultAge()).isEqualTo(Duration.ofDays(30));
    }

    @Test
    void rejectsUnknownSelectedTargetWithStableCode() {
        RetentionPolicyRegistry registry = new RetentionPolicyRegistry(
                List.of(contributor("known", 10)),
                new DataRetentionProperties()
        );

        assertThatThrownBy(() -> registry.selected(Set.of("missing")))
                .isInstanceOfSatisfying(DataRetentionException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("DATA_RETENTION_TARGET_UNKNOWN"));
    }

    @Test
    void rejectsDuplicateTargetRegistrations() {
        assertThatThrownBy(() -> new RetentionPolicyRegistry(
                List.of(contributor("duplicate", 10), contributor("duplicate", 20)),
                new DataRetentionProperties()
        )).isInstanceOf(IllegalStateException.class)
                .hasMessage("duplicate retention target: duplicate");
    }

    private static RetentionCleanupContributor contributor(String targetCode, int order) {
        return new RetentionCleanupContributor() {
            @Override
            public String targetCode() {
                return targetCode;
            }

            @Override
            public int order() {
                return order;
            }

            @Override
            public RetentionPolicyView policy() {
                return new RetentionPolicyView(
                        targetCode,
                        order,
                        RetentionAction.DELETE,
                        Duration.ofDays(30),
                        Duration.ofDays(30),
                        false
                );
            }

            @Override
            public RetentionCandidateBatch findCandidates(
                    RetentionCleanupContext context,
                    RetentionCursor cursor,
                    int limit
            ) {
                return RetentionCandidateBatch.empty();
            }

            @Override
            public RetentionMutationResult apply(
                    RetentionCleanupContext context,
                    RetentionAction action,
                    List<Long> resourceIds
            ) {
                return RetentionMutationResult.deleted(0);
            }
        };
    }
}
