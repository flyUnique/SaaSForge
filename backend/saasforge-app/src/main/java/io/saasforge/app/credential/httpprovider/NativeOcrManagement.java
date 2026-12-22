package io.saasforge.app.credential.httpprovider;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.ocr.adapter.provider.huawei.HuaweiOcrProvider.TextOperation;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.ocr.port.OcrNativeCredentials.Selection;
import io.saasforge.ocr.port.OcrNativeCredentials.Target;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.time.Clock;
import java.util.List;

import static io.saasforge.app.credential.httpprovider.HttpProviderExecutions.denied;
import static io.saasforge.app.credential.httpprovider.NativeOcrProviderRegistration.PURPOSE;
import static io.saasforge.app.credential.httpprovider.NativeOcrProviderRegistrations.Action;
import static io.saasforge.app.credential.httpprovider.NativeOcrProviderRegistrations.Revision;
import static io.saasforge.app.credential.httpprovider.NativeOcrProviderRegistrations.State;

@Service
final class NativeOcrManagement {
    static final String RECORD = "credential:platform-record";
    static final String BINDING = "credential:platform-binding";
    static final CredentialScope GLOBAL = CredentialScope.global();
    private static final String MATERIAL_USE = "credential:platform-material:use";

    @Schema(name = "NativeOcrBindingView")
    record BindingView(String id, String version, String credentialId, String materialVersion) { }
    @Schema(name = "NativeOcrProviderView")
    record ProviderView(String providerId, String revision, String version, CloudVendor vendor, String origin, String region,
            String projectId, TextOperation textOperation, Boolean singleOrientationMode, Boolean eraseSeal,
            State state, String source, BindingView binding, List<String> appIds) { }
    @Schema(name = "NativeOcrCatalog")
    record Catalog(List<ProviderView> providers, boolean canManage, boolean canBind, boolean selectionRequiresRestart) { }
    private record HuaweiOptions(TextOperation operation, boolean orientation, boolean seal) {
        String digest() { return OcrNativeCredentials.huaweiOptionsDigest(operation.name(), orientation, seal); }
    }

    private final NativeOcrProviderRegistrations registrations;
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final CredentialBindingService writes;
    private final CurrentCredentialUser users;
    private final CredentialAdoptionReadiness readiness;
    private final TransactionTemplate transactions;
    private final Clock clock;

    NativeOcrManagement(NativeOcrProviderRegistrations registrations, CredentialRepository records,
            CredentialBindingRepository bindings, CredentialBindingService writes, CurrentCredentialUser users,
            CredentialAdoptionReadiness readiness, PlatformTransactionManager manager, Clock clock) {
        this.registrations = registrations;
        this.records = records;
        this.bindings = bindings;
        this.writes = writes;
        this.users = users;
        this.readiness = readiness;
        this.transactions = new TransactionTemplate(manager);
        this.clock = clock;
    }

    Catalog list(SecurityContext supplied) {
        var user = user(supplied, "read");
        return new Catalog(registrations.list().stream().map(this::view).toList(), user.hasPermission(RECORD + ":write"),
                canBind(user), true);
    }

    ProviderView register(SecurityContext supplied, NativeOcrManagementController.Registration input) {
        var actor = user(supplied, "write").actor().actorId();
        var target = validated(input);
        return transactions.execute(status -> {
            registrations.register(new NativeOcrProviderRegistration(GLOBAL, target), actor);
            return view(require(target.selection(), false));
        });
    }

    ProviderView bind(SecurityContext supplied, Selection key, Long credentialId, long materialVersion, long expected) {
        var user = user(supplied, "read");
        if (!canBind(user)) throw denied();
        return transactions.execute(status -> {
            var revision = atVersion(key, expected);
            var registration = revision.selected().registration();
            if (!revision.operator() || revision.state() != State.STAGED || revision.selected().bindingId() != null) throw conflict();
            var binding = writes.bindScoped(user, new BindCredentialCommand(GLOBAL, credentialId, GLOBAL, registration.consumer(),
                    PURPOSE, registration.policy(), registration.scheme(), materialVersion));
            return advance(revision, State.STAGED, binding.id(), Action.BIND, user.actor().actorId(), null);
        });
    }

    ProviderView authorize(SecurityContext supplied, Selection key, Long appId, long expected, boolean grant) {
        var actor = user(supplied, "write").actor().actorId();
        return transactions.execute(status -> {
            var revision = atVersion(key, expected);
            if (revision.state() == State.RETIRED || !revision.operator() && revision.state() != State.ACTIVE) throw conflict();
            if (!(grant ? registrations.grant(key, appId, actor) : registrations.revoke(key, appId, actor))) throw conflict();
            return advance(revision, revision.state(), revision.selected().bindingId(), grant ? Action.GRANT : Action.REVOKE, actor, appId);
        });
    }

    ProviderView activate(SecurityContext supplied, Selection key, long expected) {
        var actor = user(supplied, "write").actor().actorId();
        return transactions.execute(status -> {
            var revision = atVersion(key, expected);
            if (!revision.operator() || revision.state() != State.STAGED || revision.selected().bindingId() == null
                    || registrations.appIds(key).isEmpty() || !runtimeReady(readiness, revision.selected().registration().target().vendor())) {
                throw conflict();
            }
            var binding = requireUsableBinding(revision.selected());
            return advance(revision, State.ACTIVE, binding.id(), Action.ACTIVATE, actor, null);
        });
    }

    private CredentialBinding requireUsableBinding(NativeOcrProviderRegistrations.Selected selected) {
        var registration = selected.registration();
        var binding = bindings.find(GLOBAL, selected.bindingId()).filter(registration::matches).orElseThrow(NativeOcrManagement::conflict);
        var root = records.findForUpdate(GLOBAL, binding.credentialId()).orElseThrow(NativeOcrManagement::conflict);
        var material = records.version(GLOBAL, root.id(), binding.fixedMaterialVersion()).orElseThrow(NativeOcrManagement::conflict);
        var now = clock.instant();
        if (root.status() != CredentialStatus.ACTIVE || root.kind() != registration.scheme().kind()
                || !registration.scheme().acceptsCloudVendor(root.cloudVendor()) || root.currentVersion() != binding.fixedMaterialVersion()
                || root.policyGeneration() != binding.policyGeneration() || material.kind() != root.kind()
                || root.expiresAt() != null && !root.expiresAt().isAfter(now)
                || material.expiresAt() != null && !material.expiresAt().isAfter(now)
                || records.secret(GLOBAL, root.id(), root.currentVersion()).isEmpty()
                || bindings.findForUpdate(GLOBAL, binding.id()).filter(binding::equals).isEmpty()) throw conflict();
        return binding;
    }

    static boolean runtimeReady(CredentialAdoptionReadiness readiness, CloudVendor vendor) {
        var status = readiness(readiness, vendor);
        return status == CredentialAdoptionReadiness.Status.CUTOVER || status == CredentialAdoptionReadiness.Status.VERIFIED_EMPTY;
    }

    static CredentialAdoptionReadiness.Status readiness(CredentialAdoptionReadiness readiness, CloudVendor vendor) {
        boolean signed = vendor == CloudVendor.VOLCENGINE || vendor == CloudVendor.HUAWEI;
        return readiness.status(signed ? NativeOcrProviderRegistration.SIGNED_BATCH : NativeOcrProviderRegistration.TYPE,
                signed ? NativeOcrProviderRegistration.SIGNED_STAGE : NativeOcrProviderRegistration.STAGE, false);
    }

    private ProviderView advance(Revision old, State state, Long bindingId, Action action, Long actor, Long appId) {
        if (!registrations.advance(old, state, bindingId, action, actor, appId)) throw conflict();
        return view(require(old.identity(), false));
    }

    private Revision atVersion(Selection key, long expected) {
        var revision = require(key, true);
        if (revision.version() != expected) throw conflict();
        return revision;
    }

    private Revision require(Selection key, boolean write) {
        return registrations.find(key, write, false)
                .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "OCR_NATIVE_PROVIDER_NOT_FOUND"));
    }

    private ProviderView view(Revision revision) {
        var target = revision.selected().registration().target();
        var key = target.selection();
        var options = target.vendor() == CloudVendor.HUAWEI ? options(target.optionsDigest()) : null;
        var bindingId = revision.selected().bindingId();
        BindingView binding = bindingId == null ? null : bindings.find(GLOBAL, bindingId)
                .map(value -> new BindingView(value.id().toString(), Long.toString(value.versionNo()),
                        value.credentialId().toString(), value.fixedMaterialVersion().toString())).orElse(null);
        return new ProviderView(key.id().toString(), Long.toString(key.revision()), Long.toString(revision.version()), target.vendor(),
                target.origin().toString(), target.region(), target.projectId(), options == null ? null : options.operation(),
                options == null ? null : options.orientation(), options == null ? null : options.seal(), revision.state(),
                revision.operator() ? "OPERATOR" : "LEGACY_ADOPTION", binding,
                registrations.appIds(key).stream().map(String::valueOf).toList());
    }

    private static HuaweiOptions options(String digest) {
        for (var operation : TextOperation.values()) {
            for (boolean orientation : new boolean[]{false, true}) {
                for (boolean seal : new boolean[]{false, true}) {
                    var options = new HuaweiOptions(operation, orientation, seal);
                    if (options.digest().equals(digest)) return options;
                }
            }
        }
        throw denied();
    }

    private static Target validated(NativeOcrManagementController.Registration input) {
        if (input.vendor() == null || input.origin() == null || input.origin().length() > 512) throw invalid();
        boolean huawei = input.vendor() == CloudVendor.HUAWEI;
        String options = null;
        if (huawei) {
            if (input.projectId() == null || input.textOperation() == null
                    || input.singleOrientationMode() == null || input.eraseSeal() == null) throw invalid();
            options = new HuaweiOptions(input.textOperation(), input.singleOrientationMode(), input.eraseSeal()).digest();
        } else if (input.projectId() != null || input.textOperation() != null
                || input.singleOrientationMode() != null || input.eraseSeal() != null) throw invalid();
        try {
            var target = new Target(input.vendor(), URI.create(input.origin()), input.region(), input.projectId(),
                    new Selection(MybatisPlusIdGenerator.nextId(), 1), options);
            var origin = target.origin();
            if (origin.getPort() != 443 || !safeHost(target)) throw invalid();
            return target;
        } catch (IllegalArgumentException invalid) {
            throw invalid();
        }
    }

    private static boolean safeHost(Target target) {
        var host = target.origin().getHost();
        return switch (target.vendor()) {
            case ALIYUN -> host.equals("ocr-api." + target.region() + ".aliyuncs.com");
            case TENCENT -> host.equals("ocr.tencentcloudapi.com") || host.equals("ocr." + target.region() + ".tencentcloudapi.com");
            case VOLCENGINE -> host.equals("visual.volcengineapi.com");
            case HUAWEI -> host.equals("ocr." + target.region() + ".myhuaweicloud.com");
        };
    }

    private SecurityContext user(SecurityContext supplied, String action) {
        var user = users.requireRecord(supplied, GLOBAL, action);
        if (!user.hasDataScope(RECORD, DataScopeType.ALL)) throw denied();
        return user;
    }

    private static boolean canBind(SecurityContext user) {
        return user.hasPermission(BINDING + ":write") && user.hasDataScope(BINDING, DataScopeType.ALL)
                && user.hasPermission(MATERIAL_USE);
    }

    private static CredentialException conflict() { return new CredentialException(ErrorType.CONFLICT, "OCR_NATIVE_PROVIDER_CONFLICT"); }
    private static CredentialException invalid() { return new CredentialException(ErrorType.BAD_REQUEST, "OCR_NATIVE_PROVIDER_COORDINATES_INVALID"); }
}
