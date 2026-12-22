package io.saasforge.app.metadatarelease.web;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataReleaseWebMapperProtocolTest {
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    private final MetadataReleaseWebMapper mapper = new MetadataReleaseWebMapper(json);

    @Test
    void installPlanRevisionUsesTheFullCanonicalLongString() throws Exception {
        var command = mapper.install(json.readTree("""
                {"planRevision":"9223372036854775807","idempotencyKey":"install-max"}
                """));
        assertThat(command.planRevision()).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void installPlanRevisionRejectsNumericNoncanonicalAndOutOfRangeValues() throws Exception {
        for (String value : new String[] {"1", "1.5", "\"01\"", "\"+1\"", "\"0\"", "\"-1\"", "\"9223372036854775808\"", "null"}) {
            var body = json.readTree("{\"planRevision\":" + value + ",\"idempotencyKey\":\"install\"}");
            assertThatThrownBy(() -> mapper.install(body)).as(value).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void installationProjectionRequiresActualPublicationFacts() {
        var installation = new io.saasforge.metadatarelease.port.ReleaseInstallationRepository.InstallationRecord(
                701L, 1L, 703L, io.saasforge.metadatarelease.core.model.InstallationState.RECEIVED,
                0L, null, null, null, 0L, 1L);
        assertThatThrownBy(() -> mapper.installation(installation, null)).isInstanceOf(NullPointerException.class)
                .hasMessage("publicationSummary");
    }

    @Test
    void preservesSourceTenantIdentityAndStringVersionId() throws Exception {
        var command = mapper.createBundle(json.readTree("""
                {"roots":[{"resourceType":"WORKFLOW_TEMPLATE","metadataScope":"TENANT",
                "appCode":"app-a","tenantCode":"tenant-a","resourceCode":"approval",
                "localVersionId":"9007199254740993","originDomain":"source"}]}
                """));

        assertThat(command.roots().getFirst().key().tenantCode()).isEqualTo("tenant-a");
        assertThat(command.roots().getFirst().localVersionId()).isEqualTo(9007199254740993L);
    }

    @Test
    void sourceSelectionCannotCarryAnOperatorOverride() {
        assertThatThrownBy(() -> mapper.createBundle(json.readTree("""
                {"roots":[{"resourceType":"WORKFLOW_TEMPLATE","metadataScope":"APP",
                "appCode":"app-a","tenantCode":null,"resourceCode":"approval",
                "localVersionId":"9007199254740993","originDomain":"source","actorId":"31"}]}
                """))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test
    void bindingRevisionsAreLosslessStringsAndTheTargetRemainsTyped() throws Exception {
        var command = mapper.binding(json.readTree("""
                {"logicalKey":"target-route","expectedRevision":"9223372036854775807",
                "value":{"kind":"SANDBOX_ROUTE","owner":{"scope":"APP","appId":"9007199254740993","tenantId":null},
                "code":"sandbox-main","version":"current-contract"}}
                """));
        assertThat(command.expectedRevision()).isEqualTo(Long.MAX_VALUE);
        assertThat(command.value().kind()).isEqualTo(io.saasforge.metadatarelease.core.model.BindingValue.Kind.SANDBOX_ROUTE);
        assertThatThrownBy(() -> mapper.binding(json.readTree("""
                {"logicalKey":"target-route","expectedRevision":0,"value":{"kind":"TENANT","tenantId":"9007199254740993"}}
                """))).isInstanceOf(IllegalArgumentException.class);
    }
}
