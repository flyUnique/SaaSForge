package io.saasforge.app.agent.studio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentStudioWebMapperTest {

    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    private final AgentStudioWebMapper mapper = new AgentStudioWebMapper();

    @Test
    void acceptsResetReleaseSelectorWithoutLosingLongPrecision() {
        var command = mapper.toResetDraft(body("""
                {"expectedVersionNo":"9007199254740993","releaseId":"9223372036854775807","mutationId":"reset-1"}
                """));

        assertThat(command.expectedVersionNo()).isEqualTo(9007199254740993L);
        assertThat(command.releaseId()).isEqualTo(Long.MAX_VALUE);
        assertThat(command.mutationId()).isEqualTo("reset-1");
    }

    @Test
    void acceptsResetIntoANewDraftWithVersionZero() {
        var command = mapper.toResetDraft(body("""
                {"expectedVersionNo":"0","releaseId":"601","mutationId":"reset-new"}
                """));

        assertThat(command.expectedVersionNo()).isZero();
        assertThat(command.releaseId()).isEqualTo(601L);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "appId", "app_id", "tenantId", "tenant_id", "sourceAppId", "source_app_id",
            "actorId", "userId", "createdBy", "updatedBy", "versionNo", "baseReleaseId",
            "materializedReleaseId", "avatarFileId", "avatarUrl"
    })
    void rejectsResetIdentityAndReadOnlyFields(String field) {
        JsonNode request = body("""
                {"expectedVersionNo":"1","releaseId":"601","mutationId":"reset-1","%s":"999"}
                """.formatted(field));

        assertThatThrownBy(() -> mapper.toResetDraft(request)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.5", "9223372036854775808", ""})
    void rejectsInvalidResetReleaseIds(String releaseId) {
        JsonNode request = body("""
                {"expectedVersionNo":"1","releaseId":"%s","mutationId":"reset-1"}
                """.formatted(releaseId));

        assertThatThrownBy(() -> mapper.toResetDraft(request)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "1.5", "9223372036854775808", ""})
    void rejectsInvalidResetVersions(String version) {
        JsonNode request = body("""
                {"expectedVersionNo":"%s","releaseId":"601","mutationId":"reset-1"}
                """.formatted(version));

        assertThatThrownBy(() -> mapper.toResetDraft(request)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void doesNotAllowReleaseSelectorInDraftContentValidation() {
        assertThatThrownBy(() -> mapper.toValidateDraft(body("""
                {"releaseId":"601","content":{}}
                """)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("client field is not allowed: releaseId");
    }

    @Test
    void preservesRollbackReleaseSelectorAndAliasVersionPrecision() {
        var command = mapper.toRollbackAlias(body("""
                {"releaseId":"9007199254740993","aliasCode":"main","expectedAliasVersionNo":"9223372036854775807","operationKey":"rollback-1"}
                """));

        assertThat(command.releaseId()).isEqualTo(9007199254740993L);
        assertThat(command.expectedAliasVersionNo()).isEqualTo(Long.MAX_VALUE);
        assertThat(command.aliasCode()).isEqualTo("main");
    }

    private JsonNode body(String value) {
        return json.readTree(value);
    }
}
