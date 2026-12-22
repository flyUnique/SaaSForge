package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.im.ImChannelCredentialCutover;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.ImChannelCredentialAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class ImChannelCredentialAdoptionPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void exactLegacyGrantsKeepEligibleChannelsAndOriginalUnknownHistory() throws Exception {
        var database = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        var jdbc = new JdbcTemplate(database);
        Flyway.configure().dataSource(database).locations("classpath:db/migration").load().migrate();
        PlatformSchemaFixture.seedScope(database, 2L, 1L);
        PlatformSchemaFixture.seedScope(database, 1L, 2L);
        assertThat(ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream()
                .anyMatch(entry -> entry.type().equals(ImChannelCredentialAdoptionFactory.class))).isTrue();
        var grants = List.of(channel(jdbc, 830L, 1L, 1L, true, true),
                channel(jdbc, 831L, 2L, 1L, false, false), channel(jdbc, 832L, 1L, 2L, true, false));
        delivery(jdbc, 851L, 1L, 1L, 830L, "CLAIMED");
        delivery(jdbc, 852L, 2L, 1L, 831L, "HELD");
        delivery(jdbc, 853L, 1L, 2L, 832L, "UNKNOWN");
        delivery(jdbc, 854L, 1L, 1L, 830L, "PENDING");
        var readiness = new CredentialAdoptionReadiness(database);
        ImChannelCredentialAdoptionFixture.withSource(List.of(), ignored -> {
            throw new AssertionError("preflight reads no key");
        }, source -> {
            var inventory = source.inventory(jdbc);
            assertThat(inventory).hasSize(6).allMatch(item -> !item.materialAvailable());
            var manifest = new Manifest(inventory.stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            assertThat(FileParseDeliveryAdoptionFixture.command(database, source)
                    .run(Phase.PREFLIGHT, manifest, null, null).code()).isEqualTo("MATERIAL_MISSING");
            return null;
        });
        var reads = new AtomicInteger();
        var value = new AtomicReference<>("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        ImChannelCredentialAdoptionFixture.withSource(grants, ignored -> {
            reads.incrementAndGet();
            return value.get();
        }, source -> {
            var command = FileParseDeliveryAdoptionFixture.command(database, source);
            var manifest = new Manifest(source.inventory(jdbc).stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            assertThat(command.run(Phase.PREFLIGHT, manifest, null, null).ready()).isTrue();
            assertThat(reads).hasValue(0);
            assertThat(FileParseDeliveryAdoptionFixture.restage(command, manifest, proof()).code()).isEqualTo("SOURCE_NOT_QUIESCENT");
            assertThatThrownBy(() -> ImChannelCredentialCutover.requireReady(readiness, jdbc, new MockEnvironment()))
                    .hasMessage("IM_CREDENTIAL_CUTOVER_INCOMPLETE");
            jdbc.update("""
                    update im_delivery set state='UNKNOWN', claim_token=null, claim_until=null,
                        terminal_at=now(), unresolved_acceptance=true, failure_code='IM_DELIVERY_CLAIM_EXPIRED_UNKNOWN'
                    where id=851
                    """);
            var deliveries = deliveryFacts(jdbc);
            var channels = channelFacts(jdbc);
            var events = jdbc.queryForList("select * from im_event order by source_app_id,tenant_id,conversation_id,cursor");
            var bindings = jdbc.queryForList("select * from im_external_binding order by id");
            var staged = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
            assertThat(staged.state()).isEqualTo("STAGED");
            assertThat(reads).hasValue(0);
            var attempt = Long.valueOf(staged.attemptId());
            assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
            assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).reentry()).isTrue();
            value.set("AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=");
            assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).ready()).isFalse();
            assertThat(jdbc.queryForObject("select count(*) from im_channel where secret_reference is not null", Integer.class))
                    .isEqualTo(3);
            value.set("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
            assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
            assertThat(channelFacts(jdbc)).isEqualTo(channels);
            assertThat(deliveryFacts(jdbc)).isEqualTo(deliveries);
            assertThat(jdbc.queryForList("select * from im_event order by source_app_id,tenant_id,conversation_id,cursor")).isEqualTo(events);
            assertThat(jdbc.queryForList("select * from im_external_binding order by id")).isEqualTo(bindings);
            assertThat(jdbc.queryForObject("select count(*) from im_external_binding where binding_proof_fingerprint is not null", Integer.class))
                    .isZero();
            assertThat(jdbc.queryForObject("select count(*) from im_channel where secret_reference is not null", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from im_channel_credential_binding", Integer.class)).isEqualTo(6);
            assertThat(jdbc.queryForObject("""
                    select count(*) from credential_binding where consumer_type='IM_SIGNED_HTTP_CHANNEL'
                        and bound_by_type='SYSTEM' and bound_by_id is null and bound_execution_reference=?
                    """, Integer.class, proof().executionReference())).isEqualTo(6);
            ImChannelCredentialCutover.requireReady(readiness, jdbc, new MockEnvironment());
            var slots = new io.saasforge.app.credential.im.ImChannelCredentialSlots(jdbc);
            var imported = new io.saasforge.im.core.ImChannel(830L, 1L, 1L, "opaque-830",
                    io.saasforge.im.core.ImChannelType.SIGNED_HTTP, io.saasforge.im.core.ImChannelStatus.ACTIVE,
                    530L, "main", grants.getFirst().destination(), true, 701L, 701L, null, null, 4);
            assertThat(slots.legacySelfBindingCutoff(imported)).hasValueSatisfying(cutoff ->
                    assertThat(cutoff).isAfter(java.time.Instant.now().plusSeconds(295)));
            assertThatThrownBy(() -> ImChannelCredentialCutover.requireReady(readiness, jdbc, new MockEnvironment()
                    .withProperty("saasforge.im.secret-grants[0].reference", "legacy")))
                    .hasMessage("CREDENTIAL_ADOPTION_LEGACY_CONFIGURED");
            return null;
        });
    }

    private static List<java.util.Map<String, Object>> channelFacts(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                select id, tenant_id, source_app_id, status, destination, public_key, receiver_dedupe,
                    version, created_by, updated_by, created_at, updated_at from im_channel order by id
                """);
    }

    private static List<java.util.Map<String, Object>> deliveryFacts(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                select id, tenant_id, source_app_id, state, attempts, delivery_key, receipt, claim_until, failure_code,
                    unresolved_acceptance, created_at, terminal_at from im_delivery order by id
                """);
    }

    private static EnvironmentImSecretResolver.Grant channel(JdbcTemplate jdbc, Long id, Long app, Long tenant,
            boolean enabled, boolean dedupe) {
        String destination = "https://receiver.example/im/" + id;
        jdbc.update("""
                insert into im_channel(id,tenant_id,source_app_id,public_key,type,status,definition_id,alias,
                    secret_reference,destination,receiver_dedupe,created_by,updated_by,created_at,updated_at,version)
                values (?,?,?,?,'SIGNED_HTTP',?,530,'main','legacy-reference',?,?,701,701,now(),now(),4)
                """, id, tenant, app, "opaque-" + id, enabled ? "ACTIVE" : "DISABLED", destination, dedupe);
        jdbc.update("""
                insert into im_external_binding(id,tenant_id,source_app_id,channel_id,external_subject,principal_id,status,
                    identity_reference,session_id,bound_by,bound_at,activated_by,activated_at)
                values (?,?,?,?,?,701,'ACTIVE','legacy-identity',702,701,now(),701,now())
                """, id + 500, tenant, app, id, "legacy-subject-" + id);
        return new EnvironmentImSecretResolver.Grant("legacy-reference", app, tenant, destination, "IM_FIXTURE_" + id);
    }

    private static void delivery(JdbcTemplate jdbc, Long id, Long app, Long tenant, Long channel, String state) {
        jdbc.update("""
                insert into im_conversation(id,tenant_id,source_app_id,channel_id,external_key,mode,sequence_no,
                    created_by,updated_by_type,updated_by,created_at,updated_at,version)
                values (?,?,?,?,?,'BOT',2,701,'SYS_USER',701,now(),now(),0)
                """, id + 100, tenant, app, channel, "conversation-" + id);
        jdbc.update("""
                insert into im_message(id,tenant_id,source_app_id,conversation_id,sequence_no,role,sender_id,recipient_id,
                    visibility,draft,content,created_at)
                values (?,?,?,?,1,'USER',701,701,'RECIPIENT',false,'{"parts":[{"kind":"TEXT","text":"legacy input"}]}',now()),
                       (?,?,?,?,2,'HUMAN',701,701,'RECIPIENT',false,'{"parts":[{"kind":"TEXT","text":"legacy output"}]}',now())
                """, id + 200, tenant, app, id + 100, id + 300, tenant, app, id + 100);
        jdbc.update("""
                insert into im_dispatch(id,tenant_id,source_app_id,conversation_id,message_id,requested_by,session_id,
                    identity_reference,external_binding_id,state,next_attempt_at,attempts,cancel_requested,version,created_at)
                values (?,?,?,?,?,701,702,'legacy-identity',?,'COMPLETE',now(),1,false,0,now())
                """, id + 400, tenant, app, id + 100, id + 200, channel + 500);
        jdbc.update("""
                insert into im_delivery(id,tenant_id,source_app_id,conversation_id,message_id,dispatch_id,channel_id,delivery_key,
                    state,attempts,claim_token,claim_until,next_attempt_at,created_at,version,unresolved_acceptance,terminal_at)
                values (?,?,?,?,?,?,?,?,?,1,?,case when ? then now()+interval '1 minute' end,now(),now(),0,?,
                    case when ? then now() end)
                """, id, tenant, app, id + 100, id + 300, id + 400, channel, "stable-" + id, state, state.equals("CLAIMED") ? "active-claim" : null,
                state.equals("CLAIMED"), state.equals("UNKNOWN"), state.equals("UNKNOWN"));
    }
}
