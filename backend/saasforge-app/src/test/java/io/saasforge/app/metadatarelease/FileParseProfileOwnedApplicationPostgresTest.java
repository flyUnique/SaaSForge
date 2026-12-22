package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.application.profile.FileParseProfileDefinitionValidator;
import io.saasforge.fileparsing.application.profile.FileParseProfileInstallationService;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseProfileInstallationRepository;
import io.saasforge.fileparsing.port.FileParseProfilePublication;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** PostgreSQL ownership/CAS/audit contract; processor validation has separate real-validator regressions. */
@org.springframework.boot.autoconfigure.ImportAutoConfiguration({
        io.saasforge.app.metadatarelease.config.FileParseProfileReleaseServicesConfiguration.class,
        io.saasforge.app.metadatarelease.config.FileParseProfileSourceConfiguration.class,
        io.saasforge.app.metadatarelease.config.FileParseProfileContributorConfiguration.class})
class FileParseProfileOwnedApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired FileParseProfileRepository repository;
    @Autowired FileParseProfileInstallationRepository installationRepository;
    @Autowired NativeInstallationJournal journal;
    @Autowired MetadataOwnerAuthorizationPort authority;
    @Autowired FileParseProfileDefinitionValidator actualValidator;
    @Autowired io.saasforge.iam.application.IamAuthenticationService authentication;
    @Autowired io.saasforge.metadatarelease.port.ReleasePromotionRepository receptions;
    @Autowired io.saasforge.app.metadatarelease.adapter.FileParseProfileMetadataContributor actualApplicationContributor;
    @Autowired io.saasforge.app.metadatarelease.adapter.FileParseProfilePortableArtifactExporter actualSourceExporter;

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void retiredSettingInAnImmutablePublishedSnapshotIsRejectedWithoutRewritingIt(long app) {
        var actor = context(app);
        var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        var mapper = new tools.jackson.databind.json.JsonMapper();
        var validator = ownershipValidator();
        var service = new FileParseProfileInstallationService(repository, installationRepository, validator, authority,
                journal, mapper, Clock.systemUTC());
        String code = "profile_retired_retention_" + IdWorker.getId();
        var first = definition(app, code, "Original published name", 1);
        var initial = transactions.execute(status -> repository.savePublishedSnapshot(
                new FileParseProfile(null, app, code, first.displayName(), first.businessHandlerCode(), null, FileParseProfile.Status.DRAFT),
                FileParseProfileVersion.published(app, code, 1, first.businessHandlerCode(), first, hash(first, mapper)),
                FileParseProfilePublication.user(actor), Instant.now()));
        var oldDefinition = definition(app, code, "Original published name", 2);
        var oldSnapshot = oldDefinition.toSnapshotJson(mapper);
        ((tools.jackson.databind.node.ObjectNode) oldSnapshot.get("retentionPolicy"))
                .put("candidatePayloadDaysAfterTerminal", 30);
        String oldHash = io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(oldSnapshot);
        Long oldVersionId = IdWorker.getId();
        // Represent an already published version without updating any immutable content or author.
        transactions.executeWithoutResult(status -> {
            jdbc.update("""
                    insert into file_parse_profile_version(id,app_id,profile_id,version_no,business_handler_code,status,
                        input_policy,stage_config,output_schema,quality_policy,review_policy,retention_policy,content_hash,
                        created_at,created_by_type,created_by_id,created_by_ref,updated_at,updated_by_type,updated_by_id,
                        updated_by_ref,published_at,published_by_type,published_by_id,published_by_ref,row_version_no,published_display_name)
                    select ?,app_id,profile_id,2,business_handler_code,status,input_policy,stage_config,output_schema,
                        quality_policy,review_policy,?::jsonb,?,created_at,created_by_type,created_by_id,created_by_ref,
                        updated_at,updated_by_type,updated_by_id,updated_by_ref,published_at,published_by_type,published_by_id,
                        published_by_ref,0,published_display_name
                    from file_parse_profile_version where app_id=? and id=?
                    """, oldVersionId, oldSnapshot.get("retentionPolicy").toString(), oldHash, app, initial.profileVersionId());
            jdbc.update("update file_parse_profile set current_version_id=?,status='ACTIVE',row_version_no=row_version_no+1,updated_at=clock_timestamp() where app_id=? and id=?",
                    oldVersionId, app, initial.profileId());
        });
        String immutableBefore = jdbc.queryForObject("select to_jsonb(v)::text from file_parse_profile_version v where id=?", String.class, oldVersionId);
        assertThatThrownBy(() -> repository.findVersionById(app, oldVersionId))
                .isInstanceOf(tools.jackson.core.JacksonException.class).hasMessageContaining("candidatePayloadDaysAfterTerminal");
        assertThatThrownBy(() -> service.export(actor, owner, code, oldVersionId))
                .isInstanceOf(tools.jackson.core.JacksonException.class).hasMessageContaining("candidatePayloadDaysAfterTerminal");
        var publisher = new io.saasforge.fileparsing.application.profile.FileParseProfilePublisher(
                repository, validator, mapper, Clock.systemUTC());
        assertThatThrownBy(() -> transactions.execute(status -> publisher.publish(oldDefinition, FileParseProfilePublication.user(actor))))
                .isInstanceOf(tools.jackson.core.JacksonException.class).hasMessageContaining("candidatePayloadDaysAfterTerminal");
        assertThat(jdbc.queryForObject("select to_jsonb(v)::text from file_parse_profile_version v where id=?", String.class, oldVersionId))
                .isEqualTo(immutableBefore);
        assertThat(repository.findVersionById(app == 1 ? 2L : 1L, oldVersionId)).isEmpty();
    }

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void appOwnedInstallationPreservesAuthorDraftAndRealHistoricalPresentationAndRestoresExactly(long app) {
        var original = context(app); var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        String code = "profile_install_" + IdWorker.getId();
        var mapper = new tools.jackson.databind.json.JsonMapper(); var validator = ownershipValidator();
        var service = new FileParseProfileInstallationService(repository, installationRepository, validator, authority, journal, mapper, Clock.systemUTC());
        var definition = definition(app, code, "Published name", 1);
        var initial = FileParseProfileVersion.published(app, code, 1, definition.businessHandlerCode(), definition, hash(definition, mapper));
        var published = transactions.execute(status -> repository.savePublishedSnapshot(
                new FileParseProfile(null, app, code, definition.displayName(), definition.businessHandlerCode(), null, FileParseProfile.Status.DRAFT),
                initial, FileParseProfilePublication.user(original), Instant.now()));
        var source = service.export(original, owner, code, published.profileVersionId());
        assertThat(source.content().displayName()).isEqualTo("Published name");
        var draftDefinition = definition(app, code, "Published name", 7);
        var draft = new FileParseProfileVersion(IdWorker.getId(), published.profileId(), app, code, 7, definition.businessHandlerCode(),
                FileParseProfileVersion.Status.DRAFT, draftDefinition.inputPolicy(), draftDefinition.stages(), draftDefinition.outputSchema(),
                draftDefinition.qualityPolicy(), draftDefinition.reviewPolicy(), draftDefinition.retentionPolicy(), hash(draftDefinition, mapper));
        transactions.executeWithoutResult(status -> repository.insertDraftVersion(draft, 1L, Instant.now()));
        var imported = FileParseProfileInstallationService.Content.of(definition(app, code, "Imported name", 999));
        var prepared = service.prepare(original, owner, new NativeInstallationReference(IdWorker.getId(), 1, "c".repeat(64)), imported);
        verify(validator).validate(any());
        var before = service.inspect(original, owner, code);
        assertThat(repository.findCurrentPublishedVersion(app, code)).contains(published);
        var applied = transactions.execute(status -> service.publish(original, prepared, before));
        assertThat(applied.published().versionNo()).isEqualTo(8);
        assertThat(service.export(original, owner, code, applied.published().profileVersionId()).content()).isEqualTo(imported);
        assertThat(service.export(original, owner, code, published.profileVersionId()).content().displayName()).isEqualTo("Published name");
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> jdbc.update(
                "update file_parse_profile_version set published_display_name='Forged name' where app_id=? and id=?", app, published.profileVersionId())))
                .isInstanceOf(RuntimeException.class);
        assertThat(repository.findVersionById(app, draft.profileVersionId())).contains(draft);
        assertThat(repository.findCurrentPublishedVersion(app == 1 ? 2L : 1L, code)).isEmpty();
        assertThatThrownBy(() -> service.inspect(context(app == 1 ? 2L : 1L), owner, code)).isInstanceOf(RuntimeException.class);
        var restored = transactions.execute(status -> service.restore(original, prepared, applied.published().profileVersionId(), applied.after(), before.projection()));
        assertThat(restored.projection()).isEqualTo(before.projection());
        assertThat(repository.findCurrentPublishedVersion(app, code)).contains(published);
        assertThat(repository.findVersionById(app, draft.profileVersionId())).contains(draft);
        assertThat(repository.findVersionById(app, applied.published().profileVersionId()).orElseThrow().status()).isEqualTo(FileParseProfileVersion.Status.RETIRED);
        assertThatThrownBy(() -> transactions.execute(status -> service.restore(original, prepared, applied.published().profileVersionId(), restored, before.projection())))
                .isInstanceOf(RuntimeException.class);
    }

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void firstInstallationRestoresLogicalAbsenceAndRejectedPreparationCreatesNothing(long app) {
        var original = context(app); var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        var mapper = new tools.jackson.databind.json.JsonMapper(); var validator = ownershipValidator();
        var service = new FileParseProfileInstallationService(repository, installationRepository, validator, authority, journal, mapper, Clock.systemUTC());
        String code = "profile_first_" + IdWorker.getId(); var content = FileParseProfileInstallationService.Content.of(definition(app, code, "First profile", 1));
        var before = service.inspect(original, owner, code);
        var prepared = service.prepare(original, owner, new NativeInstallationReference(IdWorker.getId(), 1, "b".repeat(64)), content);
        assertThat(repository.findStoredProfile(app, code)).isEmpty();
        var applied = transactions.execute(status -> service.publish(original, prepared, before));
        var restored = transactions.execute(status -> service.restore(original, prepared, applied.published().profileVersionId(), applied.after(), before.projection()));
        assertThat(restored.projection()).isEqualTo(before.projection());
        assertThat(restored.identityId()).isEqualTo(applied.published().profileId());
        assertThat(repository.findStoredProfile(app, code).orElseThrow().profile().status().name()).isEqualTo("WITHDRAWN");
        assertThat(repository.findCurrentPublishedVersion(app, code)).isEmpty();
        doThrow(new IllegalArgumentException("Missing actual target handler")).when(validator).validate(any());
        String rejectedCode = "profile_reject_" + IdWorker.getId();
        assertThatThrownBy(() -> service.prepare(original, owner, new NativeInstallationReference(IdWorker.getId(), 1, "a".repeat(64)),
                FileParseProfileInstallationService.Content.of(definition(app, rejectedCode, "Rejected", 1)))).isInstanceOf(IllegalArgumentException.class);
        assertThat(repository.findStoredProfile(app, rejectedCode)).isEmpty();
    }

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void currentNativeStateAndActualMissingHandlerRejectBeforePublication(long app) {
        var original = context(app); var owner = new NativeMetadataOwner(MetadataScope.APP, app, null); var mapper = new tools.jackson.databind.json.JsonMapper();
        var service = new FileParseProfileInstallationService(repository, installationRepository, ownershipValidator(), authority, journal, mapper, Clock.systemUTC());
        String code = "profile_cas_" + IdWorker.getId(); var definition = definition(app, code, "Native original", 1);
        var published = transactions.execute(status -> repository.savePublishedSnapshot(
                new FileParseProfile(null, app, code, definition.displayName(), definition.businessHandlerCode(), null, FileParseProfile.Status.DRAFT),
                FileParseProfileVersion.published(app, code, 1, definition.businessHandlerCode(), definition, hash(definition, mapper)),
                FileParseProfilePublication.user(original), Instant.now()));
        var before = service.inspect(original, owner, code);
        var prepared = service.prepare(original, owner, new NativeInstallationReference(IdWorker.getId(), 1, "d".repeat(64)), FileParseProfileInstallationService.Content.of(definition));
        transactions.executeWithoutResult(status -> assertThat(repository.updateProfileStatus(app, code, FileParseProfile.Status.DISABLED,
                before.root().rowVersionNo(), 1L, Instant.now())).isTrue());
        assertThatThrownBy(() -> transactions.execute(status -> service.publish(original, prepared, before))).isInstanceOf(RuntimeException.class);
        assertThat(repository.countHistory(app, published.profileId())).isEqualTo(1);
        var fresh = service.prepare(original, owner, new NativeInstallationReference(IdWorker.getId(), 1, "e".repeat(64)), FileParseProfileInstallationService.Content.of(definition));
        var applied = transactions.execute(status -> service.publish(original, fresh, service.inspect(original, owner, code)));
        transactions.executeWithoutResult(status -> assertThat(repository.updateProfileStatus(app, code, FileParseProfile.Status.DISABLED,
                applied.after().root().rowVersionNo(), 1L, Instant.now())).isTrue());
        assertThatThrownBy(() -> transactions.execute(status -> service.restore(original, fresh, applied.published().profileVersionId(),
                service.inspect(original, owner, code), applied.before().projection()))).isInstanceOf(RuntimeException.class);
        assertThat(repository.findVersionById(app, applied.published().profileVersionId()).orElseThrow().status()).isEqualTo(FileParseProfileVersion.Status.PUBLISHED);
        String missing = "profile_actual_missing_" + IdWorker.getId();
        var actualService = new FileParseProfileInstallationService(repository, installationRepository, actualValidator, authority, journal, mapper, Clock.systemUTC());
        assertThatThrownBy(() -> actualService.prepare(original, owner, new NativeInstallationReference(IdWorker.getId(), 1, "f".repeat(64)),
                FileParseProfileInstallationService.Content.of(definition(app, missing, "Missing handler", 1)))).isInstanceOf(RuntimeException.class);
        assertThat(repository.findStoredProfile(app, missing)).isEmpty();
    }

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void normalCodePublisherRecordsEachDeclaredNameWithoutReconstructingOldVersionPresentation(long app) {
        var original = context(app); var owner = new NativeMetadataOwner(MetadataScope.APP, app, null); var mapper = new tools.jackson.databind.json.JsonMapper();
        var validator = ownershipValidator();
        var publisher = new io.saasforge.fileparsing.application.profile.FileParseProfilePublisher(repository, validator, mapper, Clock.systemUTC());
        var service = new FileParseProfileInstallationService(repository, installationRepository, validator, authority, journal, mapper, Clock.systemUTC());
        String code = "profile_code_presentation_" + IdWorker.getId();
        var first = transactions.execute(status -> publisher.publish(definition(app, code, "First declared name", 1), FileParseProfilePublication.user(original)));
        var next = transactions.execute(status -> publisher.publish(definition(app, code, "Next declared name", 2), FileParseProfilePublication.user(original)));
        assertThat(repository.findStoredProfile(app, code).orElseThrow().profile().displayName()).isEqualTo("Next declared name");
        assertThat(service.export(original, owner, code, first.profileVersionId()).content().displayName()).isEqualTo("First declared name");
        assertThat(service.export(original, owner, code, next.profileVersionId()).content().displayName()).isEqualTo("Next declared name");
    }

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void portableMaterialProtocolUsesNativePublicationReuseAndQualifiedRevert(long app) {
        var original = context(app); var access = access(app); var owner = new NativeMetadataOwner(MetadataScope.APP, app, null); var mapper = new tools.jackson.databind.json.JsonMapper();
        var validator = ownershipValidator();
        var service = new FileParseProfileInstallationService(repository, installationRepository, validator, authority, journal, mapper, Clock.systemUTC());
        String code = "profile_protocol_" + IdWorker.getId(); var initial = definition(app, code, "Before import", 1);
        var published = transactions.execute(status -> repository.savePublishedSnapshot(
                new FileParseProfile(null, app, code, initial.displayName(), initial.businessHandlerCode(), null, FileParseProfile.Status.DRAFT),
                FileParseProfileVersion.published(app, code, 1, initial.businessHandlerCode(), initial, hash(initial, mapper)), FileParseProfilePublication.user(original), Instant.now()));
        var portableJson = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var exporter = new io.saasforge.app.metadatarelease.adapter.FileParseProfilePortableArtifactExporter(service, authentication, portableJson);
        var contributor = new io.saasforge.app.metadatarelease.adapter.FileParseProfileMetadataContributor(service, exporter, installationMaterials, portableJson, mapper, Clock.systemUTC());
        var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("FILE_PARSE_PROFILE", "APP", access.appCode(), null, code);
        var source = exporter.export(access, new io.saasforge.metadatarelease.core.model.ExportRequest(key, published.profileVersionId(), "profile-source"));
        assertThat(exporter.exportDependency(access, source.ref())).isEqualTo(source);
        assertThat(actualSourceExporter.export(access, new io.saasforge.metadatarelease.core.model.ExportRequest(key, published.profileVersionId(), "profile-source")))
                .isEqualTo(source);
        assertThat(source.payloadJson()).doesNotContain("appId", "profileId", "profileVersionId", "versionNo", "contentHash");
        var imported = FileParseProfileInstallationService.Content.of(definition(app, code, "After import", 99));
        var portablePayload = mapper.valueToTree(imported);
        String payload = portableJson.canonicalJson(portablePayload);
        var artifact = new io.saasforge.metadatarelease.core.model.PortableArtifact(
                new io.saasforge.metadatarelease.core.model.ArtifactRef(key, "profile-source", "2", portableJson.artifactDigest(key, "profile-source", "2", 1,
                        payload, List.of(), List.of(), source.capabilities(), List.of())), 1, payload, List.of(), List.of(), source.capabilities(), List.of());
        var roots = List.of(artifact.ref()); var artifacts = List.of(artifact); String bundleKey = "profile-protocol-" + IdWorker.getId();
        var bundle = new io.saasforge.metadatarelease.core.model.ReleaseBundle(2, bundleKey, roots, artifacts,
                portableJson.digestValue(Map.of("schemaVersion", 2, "originBundleKey", bundleKey, "roots", roots, "artifacts", artifacts)));
        var receipt = transactions.execute(status -> receptions.receive(access, receptions.resolveOrigin(access, "profile-source"), bundle, bundleKey, "profile owned protocol"));
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?", app, receipt.installationId());
        var material = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(IdWorker.getId(), app, access.operationTenantId(), receipt.installationId(), 1,
                artifact, owner, Map.of(), Map.of(), Map.of(), access.actor(), access.actor(), Instant.now());
        transactions.executeWithoutResult(status -> installationMaterials.create(material, contributor.descriptor().preparationMode()));
        var scope = new io.saasforge.metadatarelease.core.model.InstallScope(access, receipt.installationId(), 1);
        var tamperedPayload = portablePayload.deepCopy();
        ((tools.jackson.databind.node.ObjectNode) tamperedPayload.get("retentionPolicy"))
                .put("candidatePayloadDaysAfterTerminal", 30);
        var tampered = new io.saasforge.metadatarelease.core.model.PortableArtifact(artifact.ref(), 1,
                portableJson.canonicalJson(tamperedPayload), List.of(), List.of(), source.capabilities(), List.of());
        assertThat(contributor.validate(scope, new io.saasforge.metadatarelease.core.model.MetadataValidationInput(tampered, Map.of(), Map.of())).valid())
                .as("raw portable digest must match before schema validation").isFalse();
        for (String unknownField : List.of("unexpectedRoot", "unexpectedRetentionSetting", "candidatePayloadDaysAfterTerminal")) {
            var unknownPayload = portablePayload.deepCopy();
            var unknownFields = (tools.jackson.databind.node.ObjectNode) (unknownField.equals("unexpectedRoot")
                    ? unknownPayload : unknownPayload.get("retentionPolicy"));
            unknownFields.put(unknownField, 45);
            String unknownJson = portableJson.canonicalJson(unknownPayload);
            var unknown = new io.saasforge.metadatarelease.core.model.PortableArtifact(
                    new io.saasforge.metadatarelease.core.model.ArtifactRef(key, "profile-source", "2",
                            portableJson.artifactDigest(key, "profile-source", "2", 1, unknownJson, List.of(), List.of(), source.capabilities(), List.of())),
                    1, unknownJson, List.of(), List.of(), source.capabilities(), List.of());
            assertThat(contributor.validate(scope, new io.saasforge.metadatarelease.core.model.MetadataValidationInput(unknown, Map.of(), Map.of())).valid())
                    .as("all unknown fields, including retired settings, require rejection even with a valid portable digest").isFalse();
        }
        var prepared = contributor.prepare(scope, new io.saasforge.metadatarelease.core.model.InstallInput(material, java.util.Optional.empty()));
        assertThat(prepared.validation().valid()).as("current portable materials remain preparable").isTrue();
        assertThat(contributor.verify(scope, prepared).valid()).isTrue();
        assertThat(prepared.candidate()).isNull();
        transactions.executeWithoutResult(status -> installationMaterials.recordPreparation(prepared, access.actor(), Instant.now()));
        var plan = contributor.preview(access, receipt.installationId(), prepared, Map.of());
        assertThat(plan.findings()).isEmpty();
        var applied = transactions.execute(status -> contributor.apply(access, receipt.installationId(), plan, contributor.lockHead(access, plan), MetadataPreviousItemsFixture.unrelated(access)));
        var view = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY, Map.of(artifact.ref(), plan), Map.of(),
                Map.of(artifact.ref(), applied.nativeVersion()), Map.of(plan.key(), applied.after()));
        assertThat(contributor.validateFinalState(access, view).valid()).isTrue();
        assertThat(repository.findCurrentPublishedVersion(app, code).orElseThrow().profileVersionId()).isEqualTo(applied.nativeVersion().versionId());
        String reuseBundleKey = "profile-reuse-" + IdWorker.getId();
        var reuseBundle = new io.saasforge.metadatarelease.core.model.ReleaseBundle(2, reuseBundleKey, roots, artifacts,
                portableJson.digestValue(Map.of("schemaVersion", 2, "originBundleKey", reuseBundleKey, "roots", roots, "artifacts", artifacts)));
        var reuseReceipt = transactions.execute(status -> receptions.receive(access, receptions.resolveOrigin(access, "profile-source"), reuseBundle, reuseBundleKey, "reuse native profile"));
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?", app, reuseReceipt.installationId());
        var reuseMaterial = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(IdWorker.getId(), app, access.operationTenantId(), reuseReceipt.installationId(), 1,
                artifact, owner, Map.of(), Map.of(), Map.of(), access.actor(), access.actor(), Instant.now());
        transactions.executeWithoutResult(status -> installationMaterials.create(reuseMaterial, contributor.descriptor().preparationMode()));
        var reusePrepared = contributor.prepare(new io.saasforge.metadatarelease.core.model.InstallScope(access, reuseReceipt.installationId(), 1),
                new io.saasforge.metadatarelease.core.model.InstallInput(reuseMaterial, java.util.Optional.empty()));
        transactions.executeWithoutResult(status -> installationMaterials.recordPreparation(reusePrepared, access.actor(), Instant.now()));
        var reusePlan = contributor.preview(access, reuseReceipt.installationId(), reusePrepared, Map.of());
        assertThat(reusePlan.action()).isEqualTo(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action.REUSE);
        var reused = transactions.execute(status -> contributor.apply(access, reuseReceipt.installationId(), reusePlan, contributor.lockHead(access, reusePlan), MetadataPreviousItemsFixture.unrelated(access)));
        assertThat(contributor.verify(new io.saasforge.metadatarelease.core.model.InstallScope(access, reuseReceipt.installationId(), 1), reusePrepared).valid()).isTrue();
        assertThat(reused.nativeVersion().versionId()).isEqualTo(applied.nativeVersion().versionId());
        assertThat(reused.after()).isEqualTo(applied.after());
        assertThat(repository.countHistory(app, published.profileId())).isEqualTo(2);
        var reuseRevert = contributor.previewRevert(access, reused, reused.after(), Map.of(), java.util.Map.of());
        var preserved = transactions.execute(status -> contributor.revert(access, reuseReceipt.installationId(), reuseRevert, contributor.lockRevertHead(access, reuseRevert), MetadataPreviousItemsFixture.unrelated(access)));
        assertThat(preserved.after()).isEqualTo(applied.after());
        assertThat(actualApplicationContributor.validate(scope, new io.saasforge.metadatarelease.core.model.MetadataValidationInput(artifact, Map.of(), Map.of())).valid()).isFalse();
        var revert = contributor.previewRevert(access, applied, applied.after(), Map.of(), java.util.Map.of());
        var restored = transactions.execute(status -> contributor.revert(access, receipt.installationId(), revert, contributor.lockRevertHead(access, revert), MetadataPreviousItemsFixture.unrelated(access)));
        assertThat(((io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead) restored.after()).stateJson())
                .isEqualTo(((io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead) applied.before()).stateJson());
        assertThat(repository.findCurrentPublishedVersion(app, code)).contains(published);
        var restoredView = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.REVERT, Map.of(), Map.of(artifact.ref(), revert),
                Map.of(artifact.ref(), restored.nativeVersion()), Map.of(plan.key(), restored.after()));
        assertThat(contributor.validateFinalState(access, restoredView).valid()).isTrue();
        assertThat(mapper.valueToTree(service.export(original, owner, code, applied.nativeVersion().versionId()).content())
                .path("retentionPolicy").has("candidatePayloadDaysAfterTerminal")).isFalse();
        for (var saved : List.of(material, reuseMaterial)) {
            var persisted = installationMaterials.findById(
                    io.saasforge.metadatarelease.port.InstallationMaterialRepository.Scope.of(saved), saved.id()).orElseThrow();
            assertThat(persisted.artifact().payloadJson()).isEqualTo(payload);
            assertThat(persisted.artifact().ref().portableDigest()).isEqualTo(artifact.ref().portableDigest());
            assertThat(persisted.materialDigest()).isEqualTo(saved.materialDigest());
            assertThat(mapper.readTree(persisted.artifact().payloadJson()).path("retentionPolicy")
                    .has("candidatePayloadDaysAfterTerminal")).isFalse();
        }
    }

    private static FileParseProfileDefinitionValidator ownershipValidator() {
        var validator = mock(FileParseProfileDefinitionValidator.class);
        org.mockito.Mockito.when(validator.freezeImplementations(any())).thenAnswer(call -> call.getArgument(0));
        return validator;
    }

    private static FileParseProfileDefinition definition(long app, String code, String name, int version) {
        var transforms = io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.builtins(new tools.jackson.databind.json.JsonMapper());
        var stages = List.of(FileParseStageCode.values()).stream().map(stage -> {
            if (io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.STAGES.contains(stage)) {
                return transforms.freeze(new FileParseProfileDefinition.StageDefinition(stage,
                        "builtin." + stage.name().toLowerCase(java.util.Locale.ROOT), "1", "target-policy", 10, false, Map.of()));
            }
            return new FileParseProfileDefinition.StageDefinition(stage, "target.processor." + stage.name(), "1", "target-policy", 10, false, Map.of("retained", stage.name()));
        }).toList();
        return new FileParseProfileDefinition(app, code, name, version, "test-only-handler",
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 1, 1000), stages,
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "object"), new FileParseProfileDefinition.QualityPolicy(80),
                new FileParseProfileDefinition.ReviewPolicy(true), new FileParseProfileDefinition.RetentionPolicy(7));
    }
    private static String hash(FileParseProfileDefinition definition, ObjectMapper mapper) {
        return io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(definition.toSnapshotJson(mapper));
    }
}
