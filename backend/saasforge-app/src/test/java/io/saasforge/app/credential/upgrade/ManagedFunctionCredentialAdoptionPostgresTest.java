package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.sandbox.CloudFunctionCredentialInventory;
import io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.managedfunction.application.ManagedFunctionControlPlaneProfile;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBinding;
import io.saasforge.managedfunction.application.ManagedFunctionRouteReference;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.sandbox.cloudfunction.CloudFunctionProviderBinding;
import io.saasforge.sandbox.cloudfunction.CloudFunctionProviderBindingCodec;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;

class ManagedFunctionCredentialAdoptionPostgresTest {
    private static final String DIGEST = "sha256:" + "a".repeat(64);
    private static final String HISTORICAL = "sha256:" + "b".repeat(64);
    private static final String RUNTIME_ROUTE = """
            {"functionCode":"sandbox.runtime","runtimeCredentialReference":"runtime-old","workspaceBinding":"durable"}
            """;

    @TempDir Path directory;

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void adoptsExactHistoricalAndPublishedProfilesAndSeparateRuntimeAndLocalSources(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            Flyway.configure().dataSource(source).load().migrate();
            io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 11L, 71L);
            io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 12L, 72L);
            var jdbc = new JdbcTemplate(source);
            var fixture = seedLegacySources(jdbc, directory);
            var old = fixture.old();
            var secondary = fixture.secondary();
            var next = fixture.next();
            var before = jdbc.queryForObject("select to_jsonb(o)::text from sandbox_operation o where id=707", String.class);
            var environment = fixture.environment();
            var adapter = new ManagedFunctionCredentialAdoptionFactory().create(new CredentialAdoptionEnvironment(environment));
            var command = FileParseDeliveryAdoptionFixture.command(source, adapter);
            var manifest = new CredentialConsumerAdoptionCommand.Manifest(adapter.inventory(jdbc).stream()
                    .map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            assertThat(manifest.authorizations()).hasSize(7);
            var staged = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
            assertThat(staged.state()).as(staged.code()).isEqualTo("STAGED");
            long attempt = Long.parseLong(staged.attemptId());
            var imported = command.run(Phase.IMPORT, manifest, proof(), attempt);
            assertThat(imported.state()).as(imported.code()).isEqualTo("IMPORTED");
            assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
            var cutover = new CredentialConsumerAdoptionCommand.MaintenanceProof(
                    "credential-adoption:managed-function-cutover", Instant.now().plusSeconds(180));
            var completed = command.run(Phase.CUTOVER, manifest, cutover, attempt);
            assertThat(completed.state()).as(completed.code()).isEqualTo("CUTOVER");
            // Roll back the underlying function independently of the adopted Sandbox route.
            jdbc.update("update managed_function_route set route_config_version='v1',version_no=2 where id=702");
            jdbc.update("delete from managed_function_route_target where route_id=702");
            for (var target : List.of(old, secondary)) {
                jdbc.update("""
                        insert into managed_function_route_target(id,route_id,code,transport,invocation_mode,weight,enabled,
                            endpoint,region,function_name,qualifier,timeout_ms,created_at,updated_at,platform,control_plane_profile_code,
                            session_routing_type,session_routing_key_name)
                        values(?,702,?,'DIRECT_HTTP','SYNC',1,true,?,?,?, ?,5000,now(),now(),'ALIYUN_FC','fc-profile','HEADER','X-Fc-Session-Id')
                        """, target == old ? 704L : 709L, target.code(), target.endpoint().toString(),
                        target.region(), target.functionName(), target.qualifier());
            }
            var slots = new CloudFunctionCredentialSlots(jdbc);
            assertThat(slots.find(11L, 701L, "sandbox.runtime", old, CloudFunctionCredentialSlots.Plane.CONTROL, false).orElseThrow().accountId())
                    .isEqualTo("111111111");
            assertThat(slots.find(11L, 701L, "sandbox.runtime", next, CloudFunctionCredentialSlots.Plane.CONTROL, false).orElseThrow().accountId())
                    .isEqualTo("222222222");
            assertThat(slots.find(12L, 701L, "sandbox.runtime", old, CloudFunctionCredentialSlots.Plane.CONTROL, false)).isEmpty();
            assertThat(jdbc.queryForList("""
                    select authentication_scheme || ':' || owner_scope from credential_binding
                    where consumer_type='MANAGED_FUNCTION' order by consumer_id
                    """, String.class)).containsExactly("ALIYUN_ACCESS_KEY:APP", "BEARER:GLOBAL", "ALIYUN_ACCESS_KEY:APP", "BEARER:GLOBAL", "ALIYUN_ACCESS_KEY:APP", "BEARER:GLOBAL");
            assertThat(jdbc.queryForObject("select protocol from http_provider_registration where id=?", String.class,
                    ManagedFunctionCredentialAdoptionFactory.LEGACY_LOCAL_ID)).isEqualTo("MANAGED_FUNCTION_OPENAI");
            assertThat(jdbc.queryForObject("select to_jsonb(o)::text from sandbox_operation o where id=707", String.class))
                    .isEqualTo(before);
            assertThat(jdbc.queryForObject("select first_recovery_effect::text from sandbox_operation where id=707", String.class)).isNull();
            assertThat(jdbc.queryForList("""
                    select jsonb_array_elements_text(target_digests) from sandbox_cloud_function_publication
                    where sandbox_route_id=701 and app_id=11 and route_version_no=1
                    """, String.class)).containsExactlyInAnyOrder(CloudFunctionCredentialSlots.targetDigest(old),
                            CloudFunctionCredentialSlots.targetDigest(secondary), CloudFunctionCredentialSlots.targetDigest(next));
            assertThat(jdbc.queryForMap("""
                    select p.dispatch_authorized, p.recording_reference,
                        (p.published_by_type, p.published_by_id, p.published_at) is not distinct from
                        (r.updated_by_type, r.updated_by_id, r.updated_at) as route_actor_preserved
                    from sandbox_cloud_function_publication p join sandbox_provider_route r
                      on r.app_id=p.app_id and r.id=p.sandbox_route_id and r.version_no=p.route_version_no
                        and r.route_digest=p.route_digest
                    where p.app_id=11 and p.sandbox_route_id=701 and p.route_version_no=1
                    """)).containsEntry("dispatch_authorized", false).containsEntry("route_actor_preserved", true)
                    .containsEntry("recording_reference", cutover.executionReference());
            slots.requireFrozen(new CloudFunctionCredentialInventory(jdbc));
        }
    }

    record LegacySources(Map<String, String> environment, ManagedFunctionTargetSnapshot old,
            ManagedFunctionTargetSnapshot secondary, ManagedFunctionTargetSnapshot next) { }

    static LegacySources seedLegacySources(JdbcTemplate jdbc, Path directory) throws Exception {
        var json = JsonContractSupport.strictMapper().rebuild().findAndAddModules().build();
        var old = target("v1", "cn-hongkong", "stable", "https://runtime-old.test/invoke");
        var secondary = target("secondary", "v1", "cn-hongkong", "stable", "https://runtime-secondary.test/invoke");
        var next = target("v2", "cn-shanghai", "new", "https://runtime-new.test/invoke");
        jdbc.update("""
                insert into managed_function_route(id,app_id,function_code,route_config_version,created_at,updated_at,version_no,metadata_scope)
                values(702,11,'sandbox.runtime','v2',now(),now(),0,'APP'),(703,12,'ai.chat-completion','local-v1',now(),now(),0,'APP')
                """);
        jdbc.update("""
                insert into managed_function_route_target(id,route_id,code,transport,invocation_mode,weight,enabled,
                    endpoint,region,function_name,qualifier,timeout_ms,created_at,updated_at,platform,control_plane_profile_code,
                    session_routing_type,session_routing_key_name)
                values(704,702,?,'DIRECT_HTTP','SYNC',1,true,?,?,?, ?,5000,now(),now(),'ALIYUN_FC','fc-profile','HEADER','X-Fc-Session-Id'),
                    (705,703,'local','LOCAL','SYNC',1,true,null,null,null,null,5000,now(),now(),'GENERIC',null,'NONE',null)
                """, next.code(), next.endpoint().toString(), next.region(), next.functionName(), next.qualifier());
        ManagedFunctionLocalAdoptionFixture.assertActualSpringConfiguration(jdbc, directory.resolve("spring-disabled.json"));
        jdbc.update("""
                insert into sandbox_provider_route(id,metadata_scope,app_id,code,route_version,provider_code,protocol_version,
                    route_digest,route_snapshot,enabled,published_at,created_at,updated_at,version_no,created_by_type,updated_by_type,
                    template_scope,template_code,template_version,template_digest)
                values(701,'APP',11,'managed-fc',1,'cloud-function',?,?,cast(? as jsonb),true,now(),now(),now(),1,'SYSTEM','SYSTEM',
                    'GLOBAL','template',1,?)
                """, CloudFunctionProviderBindingCodec.PROTOCOL_VERSION, DIGEST, RUNTIME_ROUTE, DIGEST);
        insertPinned(jdbc, json, old, 706L);
        insertPinned(jdbc, json, secondary, 708L);
        jdbc.update("""
                insert into sandbox_operation(id,tenant_id,source_app_id,sandbox_id,operation_type,status,idempotency_key,request_json,
                    request_digest,fencing_token,created_at,updated_at,version_no,provider_effect_phase,provider_effect_reference_digest,provider_effect_version)
                values(707,71,11,706,'SANDBOX_KILL','UNKNOWN','original-unknown','{}',?,2,now(),now(),0,'RECONCILING',?,1)
                """, HISTORICAL, HISTORICAL);
        var oldProfile = profile("111111111", old);
        var newProfile = profile("222222222", next);
        var references = new ManagedFunctionCredentialAdoptionFactory.Deployment(List.of(
                reference(old, oldProfile, "111111111", 710L, 711L, "OLD_FC_KEY_ID", "OLD_FC_SECRET", "OLD_FC_STS", "OLD_FC_EXPIRY"),
                reference(secondary, oldProfile, "111111111", 714L, 715L, "OLD_FC_KEY_ID", "OLD_FC_SECRET", "OLD_FC_STS", "OLD_FC_EXPIRY"),
                reference(next, newProfile, "222222222", 712L, 713L, "NEW_FC_KEY_ID", "NEW_FC_SECRET", null, null)
        ), new ManagedFunctionCredentialAdoptionFactory.LocalReference("fixture-model", "https://local-ai.test/v1",
                "ai.chat-completion", "MANAGED_KEY", "SPRING_EFFECTIVE_KEY", "AI_OPENAI_COMPATIBLE_API_KEY"));
        Path file = directory.resolve("references.json");
        Files.write(file, json.writeValueAsBytes(references));
        var environment = Map.ofEntries(Map.entry("SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE", file.toString()),
                Map.entry("OLD_FC_KEY_ID", "fixture-old-key-id"), Map.entry("OLD_FC_SECRET", "fixture-old-secret"),
                Map.entry("OLD_FC_STS", "fixture-old-sts"), Map.entry("OLD_FC_EXPIRY", "2035-01-01T00:00:00Z"),
                Map.entry("NEW_FC_KEY_ID", "fixture-new-key-id"), Map.entry("NEW_FC_SECRET", "fixture-new-secret"),
                Map.entry("OLD_RUNTIME_ENV", "fixture-runtime-bearer"),
                Map.entry("MANAGED_KEY", "fixture-managed-key"), Map.entry("SPRING_EFFECTIVE_KEY", "fixture-spring-key"),
                Map.entry("AI_OPENAI_COMPATIBLE_API_KEY", "fixture-direct-key"));
        return new LegacySources(environment, old, secondary, next);
    }

    private static void insertPinned(JdbcTemplate jdbc, tools.jackson.databind.ObjectMapper json,
            ManagedFunctionTargetSnapshot target, long id) {
        var bound = new CloudFunctionProviderBinding(new ManagedFunctionRouteBinding(ManagedFunctionRouteReference.app(11L),
                "sandbox.runtime", "pinned", target.routeConfigVersion(), target, "a".repeat(64)), DIGEST, "runtime-old", "durable",
                "pinned", 71L, 11L, id);
        byte[] canonical = json.writeValueAsBytes(bound);
        String preparedDigest = SandboxContentDigests.sha256(canonical);
        var prepared = new io.saasforge.sandbox.provider.SandboxPreparedProviderBinding(
                "cloud-function", CloudFunctionProviderBindingCodec.PROTOCOL_VERSION, CloudFunctionProviderBindingCodec.FORMAT,
                canonical, preparedDigest, "pinned", Set.of());
        var stored = io.saasforge.sandbox.adapter.payload.JsonSandboxProviderBindingStorage.withoutCredentials().protect(
                new io.saasforge.sandbox.core.scope.SandboxRuntimeScope(71L, 11L), id, DIGEST, prepared);
        jdbc.update("""
                insert into sandbox_instance(id,tenant_id,source_app_id,owner_type,owner_ref,template_code,template_version,
                    template_digest,profile_code,profile_version,profile_digest,provider_code,protocol_version,provider_route_digest,
                    provider_route_snapshot,provider_session_version,status,fencing_token,expires_at,created_at,updated_at,version_no,
                    provider_binding_format,provider_binding_payload,provider_binding_digest,provider_binding_prepared_at,provider_scope_tag)
                select ?,71,11,'TEST',?,'template',1,template_digest,'profile',1,template_digest,provider_code,protocol_version,
                    route_digest,route_snapshot || '{"executionPolicy":{"networkAllowed":false,"backgroundProcessAllowed":false}}'::jsonb,
                    0,'RUNNING',3,now(),now(),now(),0,?,?,?,now(),'pinned' from sandbox_provider_route where id=701
                """, id, "historical-" + id, CloudFunctionProviderBindingCodec.FORMAT, stored.payload(), preparedDigest);
    }

    private static ManagedFunctionCredentialAdoptionFactory.CloudReference reference(ManagedFunctionTargetSnapshot target,
            ManagedFunctionControlPlaneProfile profile, String account, long controlId, long runtimeId, String idEnv, String keyEnv,
            String tokenEnv, String expiryEnv) {
        return new ManagedFunctionCredentialAdoptionFactory.CloudReference(11L, 701L, DIGEST,
                CloudFunctionCredentialSlots.targetDigest(target), controlId, profile, account, profile.credentialReference(),
                idEnv, keyEnv, tokenEnv, expiryEnv, runtimeId, "runtime-old", "OLD_RUNTIME_ENV",
                io.saasforge.metadata.MetadataScope.GLOBAL, null, "cloud-function", "cloud-function-runtime-invocation");
    }

    private static ManagedFunctionControlPlaneProfile profile(String account, ManagedFunctionTargetSnapshot target) {
        return new ManagedFunctionControlPlaneProfile("fc-profile", ManagedFunctionPlatform.ALIYUN_FC, Set.of(account),
                Set.of(target.region()), Set.of(target.functionName()), Set.of(target.qualifier()), "ref-" + account,
                Duration.ofHours(8), Duration.ofHours(1), Duration.ofHours(2), true, false, true, true);
    }

    private static ManagedFunctionTargetSnapshot target(String version, String region, String qualifier, String endpoint) {
        return target("fc", version, region, qualifier, endpoint);
    }

    private static ManagedFunctionTargetSnapshot target(String code, String version, String region, String qualifier, String endpoint) {
        return new ManagedFunctionTargetSnapshot(code, ManagedFunctionPlatform.ALIYUN_FC, ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC, 1, true, "fc-profile", region, "runtime", qualifier, URI.create(endpoint),
                ManagedFunctionSessionRouting.header("X-Fc-Session-Id"), Duration.ofSeconds(5), version);
    }
}
