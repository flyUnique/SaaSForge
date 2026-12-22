package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Revision;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.DependencyKind;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.port.FileParseDebugSourceContentPort;
import io.saasforge.security.SecurityContext;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** One authenticated metadata operation. Never a content/execution authorization or a shared cache. */
final class FileParseDebugMetadataRead {
    private static final int MAXIMUM_MEMO_ENTRIES = 512;
    private static final long MAXIMUM_SOURCE_CHARACTERS = 2_000_000;
    private static final JsonMapper JSON = new JsonMapper();
    private final SecurityContext current;
    private final FileParseRequestRepository requests;
    private final FileParseArtifactRepository artifacts;
    private final Map<Long,JsonNode> requestFacts = new HashMap<>();
    private final Map<Long,Map<Long,FileParseArtifact>> artifactFacts = new HashMap<>();
    private final FileParseDebugAuthorization authorization;
    private final FileParseDebugSourceContentPort content;
    private final Map<Long, Parsed> revisions = new HashMap<>();
    private final Set<Authority> authorized = new HashSet<>();
    private final Set<String> available = new HashSet<>();
    private long sourceCharacters;
    private record Parsed(Revision revision, FileParseVerifiedDebugSource source) { }
    private record Authority(Long sourceRequestId, String targetDigest) { }

    FileParseDebugMetadataRead(SecurityContext current, FileParseDebugAuthorization authorization, FileParseDebugSourceContentPort content, FileParseRequestRepository requests, FileParseArtifactRepository artifacts) {
        FileParseDebugRunService.requireUser(current);
        this.current = current; this.authorization = authorization; this.content = content; this.requests=requests; this.artifacts=artifacts;
    }
    FileParseVerifiedDebugSource source(Revision revision, Function<Revision, FileParseVerifiedDebugSource> parser) {
        if (!FileParseDebugRunService.requireUser(current).equals(revision.scope())) throw FileParseDebugSourceService.changed("SCOPE");
        var cached = revisions.get(revision.revisionId());
        if (cached != null) {
            if (!cached.revision().equals(revision)) throw FileParseDebugSourceService.changed("REVISION");
            return cached.source();
        }
        var source = parser.apply(revision);
        long size = revision.sourceSelection().toString().length();
        if (revisions.size() < MAXIMUM_MEMO_ENTRIES && sourceCharacters + size <= MAXIMUM_SOURCE_CHARACTERS) {
            revisions.put(revision.revisionId(), new Parsed(revision,source)); sourceCharacters += size;
        }
        return source;
    }
    void authorize(FileParseVerifiedDebugSource source, List<FileParseDebugTarget> targets, boolean checkFiles) {
        if (!FileParseDebugRunService.requireUser(current).equals(source.scope())) throw FileParseDebugSourceService.changed("SCOPE");
        if (source.sourceProfiles().isEmpty()) throw FileParseDebugSourceService.changed("PROFILE");
        if (checkFiles) verifyMetadata(source);
        for (var profile : source.sourceProfiles()) require(source.selection().sourceRequestId(),profile);
        for (var target : targets) require(source.selection().sourceRequestId(),target);
        if (!checkFiles) return;
        for (var artifact : source.artifacts()) {
            if (!artifact.requestId().equals(source.selection().sourceRequestId())) throw FileParseDebugSourceService.changed("ARTIFACT");
            var read = new FileParseDebugSourceContentPort.Read(source.scope(),current.actor().actorId(),
                    "debug-http:session:"+current.sessionId(),artifact);
            var identity=CanonicalJson.sha256Hex(JSON.valueToTree(read));
            if (!available.contains(identity)) {
                content.requireAvailable(read);
                if (available.size() < MAXIMUM_MEMO_ENTRIES) available.add(identity);
            }
        }
    }
    private void verifyMetadata(FileParseVerifiedDebugSource source) {
        var manifest=source.canonicalManifest(); var requestId=source.selection().sourceRequestId();
        if (!CanonicalJson.toCanonicalString(JSON.valueToTree(source.scope())).equals(CanonicalJson.toCanonicalString(manifest.path("scope")))
                || !source.mode().name().equals(manifest.path("mode").asString())) throw FileParseDebugSourceService.changed("MANIFEST");
        var request=requestFacts.get(requestId);
        if (request==null) {
            var value=requests.findSnapshotById(source.scope().tenantId(),source.scope().sourceAppId(),requestId).orElseThrow();
            if (!requestId.equals(value.requestId()) || !source.scope().tenantId().equals(value.tenantId())
                    || !source.scope().sourceAppId().equals(value.sourceAppId())) throw FileParseDebugSourceService.changed("SCOPE");
            request=JSON.valueToTree(Map.of("id",value.requestId(),"profileId",value.profileId(),"profileVersionId",value.profileVersionId(),
                    "handler",value.businessHandlerCode(),"bizType",value.bizType(),"bizId",value.bizId(),"inputDigest",value.inputDigest()));
            if (requestFacts.size()<MAXIMUM_MEMO_ENTRIES) requestFacts.put(requestId,request);
        }
        if (!CanonicalJson.toCanonicalString(request).equals(CanonicalJson.toCanonicalString(manifest.path("request"))))
            throw FileParseDebugSourceService.changed("REQUEST");
        var artifactPins=new HashMap<Long,String>(); var profilePins=new HashMap<Long,String>();
        for (var pin:source.pinDependencies()) {
            if (!requestId.equals(pin.sourceRequestId())) throw FileParseDebugSourceService.changed("DEPENDENCY");
            var index=pin.kind()==DependencyKind.ARTIFACT?artifactPins:pin.kind()==DependencyKind.PROFILE_VERSION?profilePins:null;
            if (index!=null && index.putIfAbsent(pin.dependencyId(),pin.digest())!=null) throw FileParseDebugSourceService.changed("DEPENDENCY");
        }
        var actual=artifactFacts.get(requestId);
        if (actual==null) {
            actual=artifacts.findByRequestId(source.scope().tenantId(),source.scope().sourceAppId(),requestId).stream()
                    .collect(java.util.stream.Collectors.toMap(FileParseArtifact::artifactId,java.util.function.Function.identity()));
            // Native manifests can be large; a non-memoized check is always safe.
            if (artifactFacts.size()<20 && actual.size()<=1000) artifactFacts.put(requestId,actual);
        }
        var seen=new HashSet<Long>();
        for (var artifact:source.artifacts()) {
            if (!seen.add(artifact.artifactId()) || !requestId.equals(artifact.requestId()) || !source.scope().tenantId().equals(artifact.tenantId())
                    || !source.scope().sourceAppId().equals(artifact.sourceAppId())
                    || !CanonicalJson.sha256Hex(JSON.valueToTree(artifact)).equals(artifactPins.get(artifact.artifactId()))
                    || !CanonicalJson.sha256Hex(JSON.valueToTree(actual.get(artifact.artifactId()))).equals(artifactPins.get(artifact.artifactId())))
                throw FileParseDebugSourceService.changed("ARTIFACT");
        }
        if (!seen.equals(artifactPins.keySet())) throw FileParseDebugSourceService.changed("ARTIFACT");
        seen.clear();
        for (var profile:source.sourceProfiles()) {
            if (!seen.add(profile.versionId()) || !source.scope().sourceAppId().equals(profile.appId())
                    || !profile.digest().equals(profilePins.get(profile.versionId()))) throw FileParseDebugSourceService.changed("PROFILE");
        }
        if (!seen.equals(profilePins.keySet())) throw FileParseDebugSourceService.changed("PROFILE");
    }
    private void require(Long requestId, FileParseDebugTarget target) {
        var key = new Authority(requestId,target.digest());
        if (!authorized.contains(key)) {
            authorization.forHttpHistoricalTargets(current,requestId,List.of(target));
            // Failed checks must never authorize a later row in the same filtered page.
            if (authorized.size() < MAXIMUM_MEMO_ENTRIES) authorized.add(key);
        }
    }
}
