package io.saasforge.app.metadatarelease;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** Starts a fresh application process on the fixture's database with all periodic dispatch disabled. */
public final class WorkflowHttpRecoveryProbe {
    private WorkflowHttpRecoveryProbe() { }

    public static void main(String[] connection) {
        try (var context = open(connection[0], connection[1], connection[2])) {
            context.getBeansOfType(AsyncJobReconciliationContributor.class).get("workflowHttpCompletion").reconcile(100);
        }
    }

    static ConfigurableApplicationContext open(String url, String username, String password) {
        return new SpringApplicationBuilder(SaaSForgeApplication.class).web(WebApplicationType.NONE).run(
                "--saasforge.env=test", "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                "--saasforge.scheduled-task.bootstrap-enabled=false", "--saasforge.scheduled-task.spring.enabled=false",
                "--saasforge.scheduled-task.registry-reconciler.enabled=false",
                "--saasforge.credential.keyring.active-version=workflow-fixture",
                "--saasforge.credential.keyring.keys.workflow-fixture=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "--spring.datasource.url=" + url, "--spring.datasource.username=" + username,
                "--spring.datasource.password=" + password);
    }
}
