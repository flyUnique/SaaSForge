package io.saasforge.app.retention.web;

import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.core.RetentionTargetView;
import io.saasforge.retention.core.RetentionResourceScope;

import java.time.Duration;
import java.util.List;

public record DataRetentionTargetResponse(
        String targetCode,
        RetentionResourceScope resourceScope,
        List<Stage> stages,
        boolean holdsSupported
) {
    public static DataRetentionTargetResponse from(RetentionTargetView resource) {
        return new DataRetentionTargetResponse(
                resource.targetCode(),
                resource.resourceScope(),
                resource.stages().stream().map(Stage::from).toList(),
                resource.holdsSupported()
        );
    }

    public record Stage(String targetCode, int order, RetentionAction action, String defaultAge,
                        String minimumAge, boolean recordDeadline) {
        static Stage from(RetentionPolicyView policy) {
            return new Stage(policy.targetCode(), policy.order(), policy.action(), formatAge(policy.defaultAge()),
                    formatAge(policy.minimumAge()), policy.recordDeadline());
        }
    }

    private static String formatAge(Duration age) {
        long secondsPerDay = Duration.ofDays(1).getSeconds();
        if (age.getNano() == 0 && age.getSeconds() % secondsPerDay == 0) {
            return "P" + age.toDays() + "D";
        }
        return age.toString();
    }
}
