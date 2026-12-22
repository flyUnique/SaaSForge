package io.saasforge.app.credential.tencentsms;

import io.saasforge.app.credential.notification.NotificationCredentialExecutionAuthority;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsProperties;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.Target;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import io.swagger.v3.oas.annotations.media.Schema;

import java.net.URI;
import java.util.List;
import java.util.Set;

import static io.saasforge.app.credential.tencentsms.TencentSmsRegistration.PURPOSE;

public class TencentSmsManagement {
    private final JdbcTencentSmsOwner owner;
    private final JdbcTemplate jdbc;
    private final CurrentCredentialUser users;
    private final CredentialBindingRepository bindings;
    private final CredentialBindingService bindingService;
    private final ManagedTencentSmsCredentials credentials;
    private final NotificationCredentialExecutionAuthority executions;
    private final TencentCloudSmsProperties legacy;
    private final TargetPolicy targets;
    private final CredentialAdoptionReadiness readiness;

    public TencentSmsManagement(JdbcTencentSmsOwner owner, JdbcTemplate jdbc, CurrentCredentialUser users,
            CredentialBindingRepository bindings, CredentialBindingService bindingService, ManagedTencentSmsCredentials credentials,
            NotificationCredentialExecutionAuthority executions, TencentCloudSmsProperties legacy, TargetPolicy targets, CredentialAdoptionReadiness readiness) {
        this.owner = owner;
        this.jdbc = jdbc;
        this.users = users;
        this.bindings = bindings;
        this.bindingService = bindingService;
        this.credentials = credentials;
        this.executions = executions;
        this.legacy = legacy;
        this.targets = targets;
        this.readiness = readiness;
    }

    public interface TargetPolicy {
        void verify(URI origin);
    }

    public Workspace read(SecurityContext context) {
        current(context, false);
        return workspace();
    }

    @Transactional
    public ProviderView create(SecurityContext context, Configuration configuration) {
        var user = current(context, true);
        lockEnrollment();
        if (!owner.accepted()) requireEmptySource();
        if (!jdbc.queryForList("select id from notification_tencent_sms_provider where provider_code=?",
                Long.class, configuration.providerCode()).isEmpty()) throw conflict();
        long id = MybatisPlusIdGenerator.nextId();
        var registration = registration(id, 1L, configuration);
        jdbc.update("""
                insert into notification_tencent_sms_provider(id,scope,app_id,provider_code,latest_revision,version_no,
                    created_by_type,created_by_id,created_at,updated_by_type,updated_by_id,updated_at)
                values(?,'GLOBAL',null,?,1,1,'SYS_USER',?,clock_timestamp(),'SYS_USER',?,clock_timestamp())
                """, id, configuration.providerCode(), user.actor().actorId(), user.actor().actorId());
        if (!owner.registerUser(registration, id, user)) throw conflict();
        if (!owner.accepted()) {
            jdbc.update("""
                    insert into notification_tencent_sms_activation(scope,registration_id,revision,source_kind,actor_type,
                        actor_id,session_id,operation_app_id,operation_tenant_id,accepted_at)
                    values('GLOBAL',?,1,'SYS_USER','SYS_USER',?,?,?,?,clock_timestamp())
                    """, id, user.actor().actorId(), user.sessionId(), user.appId(), user.tenantId());
            action(user, "ENABLE_NATIVE", id, id, null, null, id, null, 1L);
        }
        action(user, "REGISTER", id, id, null, null, id, null, 1L);
        return provider(id);
    }

    @Transactional
    public ProviderView revise(SecurityContext context, Long providerId, long expectedVersion, Configuration configuration) {
        var user = current(context, true);
        requireAccepted();
        var root = lockProvider(providerId);
        if (root.versionNo() != expectedVersion || !root.providerCode().equals(configuration.providerCode())) throw conflict();
        var next = registration(MybatisPlusIdGenerator.nextId(), Math.addExact(root.latestRevision(), 1), configuration);
        if (!owner.registerUser(next, providerId, user)) throw conflict();
        if (jdbc.update("""
                update notification_tencent_sms_provider set latest_revision=?,version_no=version_no+1,
                    updated_by_type='SYS_USER',updated_by_id=?,updated_execution_reference=null,updated_at=clock_timestamp()
                where id=? and version_no=?
                """, next.revision(), user.actor().actorId(), providerId, expectedVersion) != 1) throw conflict();
        action(user, "REVISE", providerId, next.id(), null, null, next.id(), expectedVersion, expectedVersion + 1);
        return provider(providerId);
    }

    @Transactional
    public ProviderView bind(SecurityContext context, Long providerId, long revision, Long credentialId,
            Long expectedBindingId, Long expectedBindingVersion) {
        var user = current(context, true);
        requireAccepted();
        lockProvider(providerId);
        var registration = revision(providerId, revision);
        if (!owner.lockRegistration(registration)) throw conflict();
        var previous = binding(registration);
        if (previous == null ? expectedBindingId != null || expectedBindingVersion != null
                : !previous.id().equals(expectedBindingId) || expectedBindingVersion == null
                        || previous.versionNo() != expectedBindingVersion) throw conflict();
        if (previous != null) {
            bindingService.unbindScoped(user, CredentialScope.global(), previous.id(), previous.versionNo());
        }
        var next = credentials.bindRegistration(user, registration, credentialId);
        action(user, "BIND", providerId, registration.id(), null, previous == null ? null : previous.id(), next.id(),
                previous == null ? null : previous.versionNo(), next.versionNo());
        return provider(providerId);
    }

    @Transactional
    public AppGrant grant(SecurityContext context, Long appId, Long providerId, long expectedVersion, boolean authorized) {
        var user = current(context, true);
        requireAccepted();
        lockProvider(providerId);
        requireApp(appId);
        var rows = jdbc.query("""
                select version_no,authorized from notification_tencent_sms_app_grant where provider_id=? and app_id=? for update
                """, (row, index) -> new AppGrant(appId, providerId, row.getLong(1), row.getBoolean(2)), providerId, appId);
        long version = rows.isEmpty() ? 0L : rows.getFirst().versionNo();
        if (version != expectedVersion) throw conflict();
        if (rows.isEmpty()) {
            jdbc.update("""
                    insert into notification_tencent_sms_app_grant(provider_id,app_id,authorized,version_no,
                        created_by_type,created_by_id,created_at,updated_by_type,updated_by_id,updated_at)
                    values(?,?,?,1,'SYS_USER',?,clock_timestamp(),'SYS_USER',?,clock_timestamp())
                    """, providerId, appId, authorized, user.actor().actorId(), user.actor().actorId());
        } else {
            jdbc.update("""
                    update notification_tencent_sms_app_grant set authorized=?,version_no=version_no+1,
                        updated_by_type='SYS_USER',updated_by_id=?,updated_execution_reference=null,updated_at=clock_timestamp()
                    where provider_id=? and app_id=? and version_no=?
                    """, authorized, user.actor().actorId(), providerId, appId, expectedVersion);
        }
        action(user, authorized ? "GRANT_APP" : "REVOKE_APP", providerId, null, appId, null, null, version, version + 1);
        return new AppGrant(appId, providerId, version + 1, authorized);
    }

    @Transactional
    public AppSelection select(SecurityContext context, Long appId, Long providerId, long revision, long expectedVersion) {
        var user = current(context, true);
        requireAccepted();
        lockProvider(providerId);
        requireApp(appId);
        var registration = revision(providerId, revision);
        if (!owner.authorized(registration, appId, true)) throw denied();
        var previous = jdbc.query("""
                select registration_id,version_no from notification_tencent_sms_app_selection where app_id=? for update
                """, (row, index) -> new long[]{row.getLong(1), row.getLong(2)}, appId);
        long version = previous.isEmpty() ? 0L : previous.getFirst()[1];
        if (version != expectedVersion) throw conflict();
        if (previous.isEmpty()) {
            if (jdbc.update("""
                    insert into notification_tencent_sms_app_selection(app_id,provider_id,registration_id,revision,version_no,
                        created_by_type,created_by_id,created_at,updated_by_type,updated_by_id,updated_at)
                    values(?,?,?,?,1,'SYS_USER',?,clock_timestamp(),'SYS_USER',?,clock_timestamp())
                    on conflict(app_id) do nothing
                    """, appId, providerId, registration.id(), revision, user.actor().actorId(), user.actor().actorId()) != 1) {
                throw conflict();
            }
        } else {
            jdbc.update("""
                    update notification_tencent_sms_app_selection set provider_id=?,registration_id=?,revision=?,version_no=version_no+1,
                        updated_by_type='SYS_USER',updated_by_id=?,updated_execution_reference=null,updated_at=clock_timestamp()
                    where app_id=? and version_no=?
                    """, providerId, registration.id(), revision, user.actor().actorId(), appId, expectedVersion);
        }
        action(user, "SELECT_REVISION", providerId, registration.id(), appId, previous.isEmpty() ? null : previous.getFirst()[0],
                registration.id(), version, version + 1);
        return new AppSelection(appId, providerId, registration.id(), revision, version + 1);
    }

    private void requireAccepted() {
        if (!owner.accepted()) throw new CredentialException(ErrorType.CONFLICT, "TENCENT_SMS_ADOPTION_REQUIRED");
    }

    @Transactional
    public ProviderView unbind(SecurityContext context, Long providerId, long revision, Long bindingId, long version) {
        var user = current(context, true);
        requireAccepted();
        lockProvider(providerId);
        var registration = revision(providerId, revision);
        if (!owner.lockRegistration(registration)) throw conflict();
        var previous = binding(registration);
        if (previous == null || !previous.id().equals(bindingId) || previous.versionNo() != version) throw conflict();
        bindingService.unbindScoped(user, CredentialScope.global(), bindingId, version);
        action(user, "UNBIND", providerId, registration.id(), null, bindingId, null, version, version + 1);
        return provider(providerId);
    }

    private void lockEnrollment() {
        // Match offline adoption's owner order and fence a first live enrollment against legacy writers.
        jdbc.execute("""
                lock table async_job,message_request,message_delivery,message_template,notification_tencent_sms_activation
                    in share row exclusive mode
                """);
    }

    private void requireEmptySource() {
        if (readiness.status(TencentSmsRegistration.TYPE, TencentSmsCredentialCutover.STAGE, false)
                == CredentialAdoptionReadiness.Status.UNVERIFIED || legacy.isEnabled() || hasText(legacy.getSecretId()) || hasText(legacy.getSecretKey())
                || Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from message_delivery d
                        join message_request r on r.id=d.request_id and r.tenant_id=d.tenant_id
                        left join message_template t on t.id=d.template_id and t.app_id=r.source_app_id
                        where d.channel='SMS' and d.wrapped_sms_effect_version is null
                            and coalesce(nullif(btrim(t.config_payload->>'providerRoute'),''),'TENCENT_CLOUD')='TENCENT_CLOUD')
                    """, Boolean.class))) {
            throw new CredentialException(ErrorType.CONFLICT, "TENCENT_SMS_ADOPTION_REQUIRED");
        }
    }

    private SecurityContext current(SecurityContext context, boolean write) {
        users.requireSession(context);
        var user = users.require(context, write ? NotificationCredentialExecutionAuthority.MANAGE : "notification:message:read",
                write ? "credential:platform-binding:write" : "credential:platform-record:read",
                write ? "credential:platform-material:use" : "credential:platform-record:read");
        if (!user.isSuperAdmin() || !"ADMIN".equals(user.tenantContext().tenantType())
                || !user.hasDataScope("notification:message", DataScopeType.ALL)) throw denied();
        executions.requireActiveScope(user, TencentSmsManagement::denied);
        return user;
    }

    private TencentSmsRegistration registration(Long id, long revision, Configuration configuration) {
        try {
            var origin = URI.create(configuration.origin() == null ? "https://sms.tencentcloudapi.com" : configuration.origin());
            targets.verify(origin);
            return new TencentSmsRegistration(id, revision, new Target(origin, configuration.region(), configuration.providerCode(),
                    configuration.sdkAppId(), configuration.sign(), configuration.senderId()), configuration.templateIds());
        } catch (RuntimeException invalid) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "TENCENT_SMS_CONFIGURATION_INVALID");
        }
    }

    private void requireApp(Long appId) {
        if (jdbc.queryForList("select id from sys_app where id=? and status='ACTIVE' for share", Long.class, appId).isEmpty()) {
            throw denied();
        }
    }

    private ProviderRoot lockProvider(Long id) {
        return jdbc.query("""
                select provider_code,latest_revision,version_no from notification_tencent_sms_provider where id=? and scope='GLOBAL' for update
                """, (row, index) -> new ProviderRoot(row.getString(1), row.getLong(2), row.getLong(3)), id)
                .stream().findFirst().orElseThrow(TencentSmsManagement::denied);
    }

    private TencentSmsRegistration revision(Long providerId, long revision) {
        return owner.findRevision(providerId, revision).orElseThrow(TencentSmsManagement::denied);
    }

    private CredentialBinding binding(TencentSmsRegistration registration) {
        return bindings.findActiveConsumer(CredentialScope.global(), registration.consumer(), PURPOSE)
                .filter(registration::matchesBinding).orElse(null);
    }

    private Workspace workspace() {
        return new Workspace(owner.providerIds().stream().map(this::provider).toList(),
                jdbc.query("select app_id,provider_id,version_no,authorized from notification_tencent_sms_app_grant order by app_id,provider_id",
                        (row, index) -> new AppGrant(row.getLong(1), row.getLong(2), row.getLong(3), row.getBoolean(4))),
                jdbc.query("select app_id,provider_id,registration_id,revision,version_no from notification_tencent_sms_app_selection order by app_id",
                        (row, index) -> new AppSelection(row.getLong(1), row.getLong(2), row.getLong(3), row.getLong(4), row.getLong(5))));
    }

    private ProviderView provider(Long providerId) {
        var root = jdbc.queryForMap("select provider_code,version_no from notification_tencent_sms_provider where id=?", providerId);
        var revisions = owner.revisions(providerId).stream().map(registration -> {
            var target = registration.target();
            var binding = binding(registration);
            return new RevisionView(registration.id(), registration.revision(), target.origin().toString(), target.region(),
                    target.sdkAppId(), target.sign(), target.senderId(), registration.templateIds(),
                    binding == null ? null : binding.credentialId(), binding == null ? null : binding.id(), binding == null ? null : binding.versionNo(),
                    credentials.readyPolicy(registration).isPresent());
        }).toList();
        return new ProviderView(providerId, root.get("provider_code").toString(), ((Number) root.get("version_no")).longValue(), revisions);
    }

    private void action(SecurityContext user, String action, Long providerId, Long registrationId, Long appId,
            Long before, Long after, Long beforeVersion, Long afterVersion) {
        jdbc.update("""
                insert into notification_tencent_sms_action(id,action,provider_id,registration_id,target_app_id,before_reference,
                    after_reference,before_version,after_version,actor_type,actor_id,session_id,operation_app_id,
                    operation_tenant_id,occurred_at)
                values(?,?,?,?,?,?,?,?,?,'SYS_USER',?,?,?,?,clock_timestamp())
                """, MybatisPlusIdGenerator.nextId(), action, providerId, registrationId, appId, before, after,
                beforeVersion, afterVersion, user.actor().actorId(), user.sessionId(), user.appId(), user.tenantId());
    }

    private static boolean hasText(String value) { return value != null && !value.isBlank(); }
    private static CredentialException denied() { return new CredentialException(ErrorType.FORBIDDEN, "TENCENT_SMS_MANAGEMENT_DENIED"); }
    private static CredentialException conflict() { return new CredentialException(ErrorType.CONFLICT, "TENCENT_SMS_VERSION_CONFLICT"); }
    private record ProviderRoot(String providerCode, long latestRevision, long versionNo) { }
    public record Configuration(String providerCode, String origin, String region, String sdkAppId, String sign,
            String senderId, Set<String> templateIds) { }
    @Schema(name = "TencentSmsWorkspace")
    public record Workspace(List<ProviderView> providers, List<AppGrant> appGrants, List<AppSelection> appSelections) { }
    @Schema(name = "TencentSmsProviderView")
    public record ProviderView(Long providerId, String providerCode, long versionNo, List<RevisionView> revisions) { }
    @Schema(name = "TencentSmsRevisionView")
    public record RevisionView(Long registrationId, long revision, String origin, String region, String sdkAppId, String sign,
            String senderId, Set<String> templateIds, Long credentialId, Long bindingId, Long bindingVersion, boolean ready) { }
    @Schema(name = "TencentSmsAppGrant")
    public record AppGrant(Long appId, Long providerId, long versionNo, boolean authorized) { }
    @Schema(name = "TencentSmsAppSelection")
    public record AppSelection(Long appId, Long providerId, Long registrationId, long revision, long versionNo) { }
}
