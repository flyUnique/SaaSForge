package io.saasforge.app.credential.upgrade;

import com.qcloud.cos.COSClient;
import com.qcloud.cos.ClientConfig;
import com.qcloud.cos.auth.BasicCOSCredentials;
import com.qcloud.cos.http.HttpMethodName;
import com.qcloud.cos.model.GeneratePresignedUrlRequest;
import com.qcloud.cos.region.Region;
import com.qcloud.cos.utils.UrlEncoderUtils;
import io.saasforge.app.credential.storage.StorageCredentialPolicy;
import io.saasforge.app.credential.storage.StorageLegacySourceFingerprint;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.Authorization;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.BindingPlan;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.SourceCoordinate;
import io.saasforge.app.credential.upgrade.StorageCredentialAdoptionFactory.Deployment;
import io.saasforge.app.credential.upgrade.StorageCredentialAdoptionFactory.Origin;
import io.saasforge.app.credential.upgrade.StorageCredentialAdoptionFactory.TargetReference;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.file.adapter.storage.BoundedStorageDns;
import io.saasforge.file.adapter.storage.tencent.ManagedTencentCosObjectStorage;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.minio.BucketExistsArgs;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.MinioClient;
import io.minio.Utils;
import io.minio.Http.Method;
import okhttp3.HttpUrl;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.InetAddress;
import java.net.URI;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.digest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

/** Safe projection of the predecessor's actual rows and explicitly approved physical target coordinates. */
final class StorageLegacyInventory {
    private static final CredentialScope GLOBAL = CredentialScope.global();
    private static final int MAX_FILES = 100_000;
    // Used only for the installed SDKs' local serialization checks. The old signing calls here cannot dial a peer.
    private static final String LOCAL_SIGNER = "offline-coordinate-check";
    private static final String FILES = """
            select asset.id,asset.tenant_id,asset.file_code,asset.object_key,asset.storage_provider,asset.storage_bucket,
                asset.idempotency_key,asset.status,asset.upload_mode,asset.upload_expires_at,asset.object_version,
                to_jsonb(asset)::text asset_fact, b.origin_count,b.origin_binding_id,b.origin_app_id,b.binding_facts,
                """ + StorageLegacySourceFingerprint.HOLD_FACTS_SQL + """
                as hold_facts
            from file_asset asset
            left join (
                select binding.file_id,count(*) filter (where origin.matches) origin_count,
                    min(binding.id) filter (where origin.matches) origin_binding_id,
                    min(app.id) filter (where origin.matches and tenant.id is not null) origin_app_id,
                    jsonb_agg(to_jsonb(binding) order by binding.id)::text binding_facts
                from file_binding binding join file_asset f on f.id=binding.file_id
                left join sys_app app on app.id=binding.source_app_id
                left join sys_tenant tenant on tenant.id=binding.tenant_id
                cross join lateral (values (binding.tenant_id=f.tenant_id and binding.bound_at=f.created_at
                    and binding.bound_by_type=f.created_by_type and binding.bound_by_id is not distinct from f.created_by_id))
                    origin(matches)
                group by binding.file_id
            ) b on b.file_id=asset.id
            where asset.object_key not like 'classpath:%' order by asset.id limit 100001
            """;

    record Pin(Origin origin, String fileCode, String objectKey, String nativeObjectPath, String idempotencyKey, String status, String mode,
            OffsetDateTime uploadExpiresAt, String fingerprint) { }

    record Candidate(TargetReference reference, Target target, List<Pin> pins, Authorization authorization) { }

    private record Asset(long id, long tenantId, String code, String objectKey, String provider, String bucket,
            String idempotencyKey, String status, String mode, OffsetDateTime uploadExpiresAt, String objectVersion,
            String fingerprint, long origins, Long bindingId, Long sourceAppId) { }

    private record PhysicalObject(String provider, String bucket, String nativePath) { }

    private StorageLegacyInventory() { }

    static Map<Long, Candidate> load(JdbcTemplate jdbc, Deployment deployment) {
        // PostgreSQL JSON timestamps must hash identically on each maintenance session.
        jdbc.queryForObject("select set_config('TimeZone','UTC',true)", String.class);
        // The legacy owner adapter cannot establish modern File obligations or current selections.
        // Keep mixed deployments at their existing state until their inventory has its own verification.
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_storage_write_obligation)
                    or exists(select 1 from file_storage_target_selection)
                """, Boolean.class))) throw failure("STORAGE_MANAGED_INVENTORY_REQUIRES_VERIFICATION");
        var targets = new LinkedHashMap<Long, Target>();
        for (var reference : deployment.targets()) {
            var target = validateTarget(reference);
            if (targets.putIfAbsent(target.revisionId(), target) != null) throw failure("STORAGE_LEGACY_TARGET_INVALID");
            if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from sys_tenant where id=? and status='ACTIVE' and tenant_type in ('ADMIN','PLATFORM'))
                    """, Boolean.class, reference.platformTenantId()))) throw failure("STORAGE_LEGACY_PLATFORM_TENANT_INVALID");
        }

        var origins = new HashMap<Long, Origin>();
        for (var origin : deployment.origins()) {
            if (!targets.containsKey(origin.targetRevisionId()) || origins.putIfAbsent(origin.fileId(), origin) != null)
                throw failure("STORAGE_ORIGIN_AMBIGUOUS");
        }

        if (targets.isEmpty() && Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_storage_target_revision)
                """, Boolean.class))) throw failure("STORAGE_MANAGED_INVENTORY_REQUIRES_VERIFICATION");

        var assets = jdbc.query(FILES, (rs, row) -> new Asset(rs.getLong("id"), rs.getLong("tenant_id"), rs.getString("file_code"),
                rs.getString("object_key"), provider(rs.getString("storage_provider")), rs.getString("storage_bucket"),
                rs.getString("idempotency_key"), rs.getString("status"), rs.getString("upload_mode"),
                rs.getObject("upload_expires_at", OffsetDateTime.class), rs.getString("object_version"),
                StorageLegacySourceFingerprint.digest(rs), rs.getLong("origin_count"),
                rs.getObject("origin_binding_id", Long.class), rs.getObject("origin_app_id", Long.class)));
        if (assets.size() > MAX_FILES) throw failure("STORAGE_LEGACY_INVENTORY_TOO_LARGE");

        var pins = new HashMap<Long, List<Pin>>();
        var physical = new HashSet<PhysicalObject>();
        for (var asset : assets) {
            // An authority alias (old/current SDK host or another registered revision) must not hide a duplicate key.
            String nativePath = nativeObjectPath(asset.provider(), asset.bucket(), asset.objectKey());
            if (!physical.add(new PhysicalObject(asset.provider(), asset.bucket(), nativePath)))
                throw failure("STORAGE_OBJECT_ALIAS");
            var origin = origins.remove(asset.id());
            requireOrigin(asset, origin);
            var target = targets.get(origin.targetRevisionId());
            if (!target.provider().equals(asset.provider()) || !target.bucket().equals(asset.bucket()))
                throw failure("STORAGE_LEGACY_TARGET_CHANGED");
            if (asset.objectVersion() != null) throw failure("STORAGE_OBJECT_VERSION_UNSUPPORTED");
            pins.computeIfAbsent(target.revisionId(), ignored -> new ArrayList<>()).add(new Pin(origin, asset.code(),
                    asset.objectKey(), nativePath, asset.idempotencyKey(), asset.status(), asset.mode(), asset.uploadExpiresAt(), asset.fingerprint()));
        }
        if (!origins.isEmpty()) throw failure("STORAGE_ORIGIN_UNPROVEN");
        var result = new LinkedHashMap<Long, Candidate>();
        for (var reference : deployment.targets()) {
            var target = targets.get(reference.revisionId());
            var owned = List.copyOf(pins.getOrDefault(target.revisionId(), List.of()));
            if (owned.isEmpty() && !reference.current()) throw failure("STORAGE_LEGACY_TARGET_UNREFERENCED");
            validateWirePaths(target, owned);
            var revision = Sha256Digests.framed("storage-predecessor-target-v1", digest(reference),
                    digest(owned.stream().map(pin -> Sha256Digests.framed(pin.fingerprint(), Long.toString(pin.origin().fileId()),
                            Long.toString(pin.origin().tenantId()), Long.toString(pin.origin().sourceAppId()),
                            Long.toString(pin.origin().bindingId()), pin.nativeObjectPath())).toList()));
            var authorization = new Authorization(new SourceCoordinate(StorageCredentialPolicy.TYPE, GLOBAL, target.revisionId(),
                    null, null, revision), reference.materialOrigin(), GLOBAL, new BindingPlan(GLOBAL, StorageCredentialPolicy.TYPE,
                    StorageCredentialPolicy.OBJECTS, StorageCredentialPolicy.legacyPolicy(target), StorageCredentialPolicy.scheme(target), 1, true));
            result.put(target.revisionId(), new Candidate(reference, target, owned, authorization));
        }
        return result;
    }

    private static void requireOrigin(Asset asset, Origin origin) {
        if (asset.origins() > 1) throw failure("STORAGE_ORIGIN_AMBIGUOUS");
        if (origin == null || origin.tenantId() != asset.tenantId()
                || !Objects.equals(origin.bindingId(), asset.bindingId())
                || !Objects.equals(origin.sourceAppId(), asset.sourceAppId())) throw failure("STORAGE_ORIGIN_UNPROVEN");
    }

    private static String provider(String selector) {
        return switch (selector.toLowerCase(Locale.ROOT)) {
            case "minio" -> "MINIO";
            case "cos", "tencent-cos" -> "COS";
            default -> throw failure("STORAGE_LEGACY_TARGET_INVALID");
        };
    }

    private static Target validateTarget(TargetReference reference) {
        try {
            var target = reference.target();
            URI endpoint = URI.create(target.endpoint());
            if (!(endpoint.getRawPath().isEmpty() || endpoint.getRawPath().equals("/")) || endpoint.getPort() == 0
                    || endpoint.getPort() > 65535 || endpoint.getHost().endsWith(".") || !target.region().matches("[a-z0-9-]{1,64}"))
                throw failure("STORAGE_LEGACY_TARGET_INVALID");
            if ("MINIO".equals(target.provider())) {
                if (target.boundedReadRegion() != null && !target.boundedReadRegion().matches("[a-z0-9-]{1,64}"))
                    throw failure("STORAGE_LEGACY_TARGET_INVALID");
                BucketExistsArgs.builder().bucket(target.bucket()).build();
                if ("http".equals(endpoint.getScheme()) && "localhost".equalsIgnoreCase(endpoint.getHost())) {
                    try (var dns = new BoundedStorageDns()) {
                        var resolved = dns.lookup(endpoint.getHost());
                        if (resolved.isEmpty() || !resolved.stream().allMatch(InetAddress::isLoopbackAddress))
                            throw failure("STORAGE_LEGACY_TARGET_INVALID");
                    }
                }
            } else if (!endpoint.equals(ManagedTencentCosObjectStorage.legacyRegionalEndpoint(target.bucket(), target.region()))) {
                throw failure("STORAGE_LEGACY_TARGET_INVALID");
            }
            StorageCredentialPolicy.legacyPolicy(target);
            return target;
        } catch (RuntimeException | java.net.UnknownHostException invalid) {
            throw failure("STORAGE_LEGACY_TARGET_INVALID");
        }
    }

    private static void validateWirePaths(Target target, List<Pin> pins) {
        var endpoint = HttpUrl.get(target.endpoint());
        try {
            if ("MINIO".equals(target.provider())) {
                try (var signer = MinioClient.builder().endpoint(target.endpoint()).credentials(LOCAL_SIGNER, LOCAL_SIGNER).build()) {
                    var regions = target.boundedReadRegion() == null ? List.of(target.region())
                            : List.of(target.region(), target.boundedReadRegion());
                    for (var pin : pins) {
                        var object = pin.objectKey();
                        for (var region : regions) {
                            var signed = signer.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder().bucket(target.bucket())
                                    .object(object).region(region).method(Method.GET).expiry(60).build());
                            requirePath(endpoint, URI.create(signed), pin.nativeObjectPath());
                        }
                    }
                }
            } else {
                var config = new ClientConfig(new Region(target.region()));
                config.setPrintShutdownStackTrace(false);
                var signer = new COSClient(new BasicCOSCredentials(LOCAL_SIGNER, LOCAL_SIGNER), config);
                try {
                    for (var pin : pins) {
                        var key = pin.objectKey();
                        if (key.startsWith("/")) throw failure("STORAGE_OBJECT_KEY_UNREPRESENTABLE");
                        var signed = signer.generatePresignedUrl(new GeneratePresignedUrlRequest(target.bucket(), key, HttpMethodName.GET));
                        requirePath(endpoint, signed.toURI(), pin.nativeObjectPath());
                    }
                } finally {
                    signer.shutdown();
                }
            }
        } catch (Exception invalid) {
            throw failure("STORAGE_OBJECT_KEY_UNREPRESENTABLE");
        }
    }

    private static String nativeObjectPath(String provider, String bucket, String key) {
        // Match the predecessor SDKs. MinIO drops repeated empty interior segments while
        // COS percent-encodes them. Keeping the source key separately detects physical aliases.
        return "MINIO".equals(provider) ? "/" + Utils.encode(bucket) + "/" + Utils.encodePath(key)
                : UrlEncoderUtils.encodeUrlPath("/" + key);
    }

    private static void requirePath(HttpUrl endpoint, URI signed, String expected) {
        var wire = HttpUrl.get(signed);
        if (!endpoint.scheme().equals(wire.scheme()) || !endpoint.host().equals(wire.host()) || endpoint.port() != wire.port()
                || !expected.equals(signed.getRawPath()) || !expected.equals(wire.encodedPath()))
            throw failure("STORAGE_OBJECT_KEY_UNREPRESENTABLE");
    }
}
