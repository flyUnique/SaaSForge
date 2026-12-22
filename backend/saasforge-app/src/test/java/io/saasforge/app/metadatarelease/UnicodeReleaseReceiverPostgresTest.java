package io.saasforge.app.metadatarelease;

import io.saasforge.error.ApplicationException;
import io.saasforge.metadatarelease.core.model.InstallationState;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class UnicodeReleaseReceiverPostgresTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void unicodeReceiverSucceedsAndSameIngressAsciiReplacementCannotWrite() throws Exception {
        try (var fixture = new TwoEnvironmentReportPromotionFixture(SOURCE, TARGET, "??", "预发")) {
            var source = fixture.sourceAccess();
            var key = fixture.issueReceiverKey();
            var alternate = fixture.mirrorReceiverKeyInSource(key);
            var target = fixture.createTarget(source, "unicode-verified", "预发", fixture.saveReceiverKey(key.rawApiKey()));
            Long bundle = fixture.attachmentBundle();
            var relay = fixture.receiver();
            String switched = "unicode-same-ingress-replacement";
            relay.route(call -> call.path().endsWith("/v2/bundles") ? alternate : null);
            try {
                assertThatThrownBy(() -> fixture.promotions().push(source, bundle, target.id(), switched))
                        .isInstanceOfSatisfying(ApplicationException.class, rejected -> assertThat(rejected.details())
                                .containsEntry("targetErrorCode", "METADATA_RELEASE_RECEIVER_DESTINATION_MISMATCH"));
            } finally {
                relay.route(call -> null);
            }
            assertThat(fixture.sourceJdbc().queryForObject(
                    "select count(*) from metadata_release_installation where request_key=?", Long.class, switched)).isZero();

            var receipt = fixture.promotions().push(source, bundle, target.id(), switched);
            assertThat(receipt.targetEnvironmentId()).isEqualTo("预发");
            assertThat(receipt.state()).isEqualTo(InstallationState.RECEIVED);
            assertThat(fixture.targetJdbc().queryForObject("""
                    select count(*) from metadata_release_attachment where installation_id=? and state='AVAILABLE'
                    """, Long.class, receipt.installationId())).isOne();

            String attachment = "unicode-switched-attachment";
            relay.route(call -> call.path().contains("/attachments/") ? alternate : null);
            try {
                assertThatThrownBy(() -> fixture.promotions().push(source, bundle, target.id(), attachment))
                        .isInstanceOfSatisfying(ApplicationException.class, rejected -> assertThat(rejected.details())
                                .containsEntry("targetErrorCode", "METADATA_RELEASE_RECEIVER_DESTINATION_MISMATCH"));
            } finally {
                relay.route(call -> null);
            }
            assertThat(fixture.sourceJdbc().queryForObject("select count(*) from metadata_release_attachment", Long.class)).isZero();
            var completed = fixture.promotions().push(source, bundle, target.id(), attachment);
            assertThat(fixture.targetJdbc().queryForObject("""
                    select count(*) from metadata_release_attachment where installation_id=? and state='AVAILABLE'
                    """, Long.class, completed.installationId())).isOne();
        }
    }
}
