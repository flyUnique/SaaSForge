package io.saasforge.fileparsing.application.toolflow.query;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.application.debug.FileParseDebugOutputService;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.query.FileParseQueryApplicationService;
import io.saasforge.fileparsing.application.security.FileParseHttpUserContexts;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadAccess;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Objects;

/** Existing current Handler/Profile/File policy for historical facts; no raw bytes or execution authority are created. */
public final class FileParseFlowCurrentReadAccess implements FileParseFlowReadAccess {
    private static final int MAXIMUM_SOURCE_FILES = 100000;
    private static final int FILE_CHECK_BATCH = 10000;
    private final FileParseQueryApplicationService queries;
    private final FileParseArtifactRepository artifacts;
    private final FileParseDebugSourceService sources;
    private final FileParseDebugRepository debug;
    private final FileParseDebugOutputService outputs;
    private final FileParseDebugAuthorization authorization;
    private final FileParseDebugOutputFilePort files;

    public FileParseFlowCurrentReadAccess(FileParseQueryApplicationService queries, FileParseArtifactRepository artifacts,
            FileParseDebugSourceService sources, FileParseDebugRepository debug, FileParseDebugOutputService outputs,
            FileParseDebugAuthorization authorization, FileParseDebugOutputFilePort files) {
        this.queries = Objects.requireNonNull(queries);
        this.artifacts = Objects.requireNonNull(artifacts);
        this.sources = Objects.requireNonNull(sources);
        this.debug = Objects.requireNonNull(debug);
        this.outputs = Objects.requireNonNull(outputs);
        this.authorization = Objects.requireNonNull(authorization);
        this.files = Objects.requireNonNull(files);
    }

    @Override
    public void production(SecurityContext context, Long requestId, boolean sensitive) {
        FileParseHttpUserContexts.requireSession(context, "FILE_PARSE_FLOW_FORBIDDEN");
        queries.authorizeTechnicalRead(context, requestId, sensitive);
    }

    @Override
    public void debug(SecurityContext context, Long runId, Long runCaseId, boolean sensitive) {
        var material = material(context, runId, runCaseId);
        sources.authorizeCaseLifecycleHttp(context, material.source());
        authorization.forHttpHistoricalTargets(context, material.revision().sourceRequestId(), material.targets());
        if (sensitive) {
            var selected = material.source().artifacts();
            bounded(selected.size());
            var profiles = material.source().sourceProfiles().stream().map(value -> value.versionId()).distinct().toList();
            if (selected.isEmpty()) {
                sources.authorizeHistoricalSourceMetadataHttp(context, material.revision().sourceRequestId(), List.of(), profiles);
            } else {
                for (int offset = 0; offset < selected.size(); offset += FILE_CHECK_BATCH) {
                    sources.authorizeHistoricalSourceMetadataHttp(context, material.revision().sourceRequestId(),
                            selected.subList(offset, Math.min(selected.size(), offset + FILE_CHECK_BATCH)), profiles);
                }
            }
            var technical = debug.technicalFiles(material.run().scope(), runId, runCaseId);
            bounded(technical.size());
            for (var file : technical) {
                files.requireTechnicalAvailable(context, file);
            }
        }
    }

    @Override
    public void output(SecurityContext context, FlowRunSnapshot run, Long nodeId) {
        FileParseFlowContracts.positiveId(nodeId);
        var owner = run.owner();
        if (!owner.scope().tenantId().equals(context.tenantId()) || !owner.scope().sourceAppId().equals(context.appId())) {
            throw missing();
        }
        if (owner instanceof FileParseFlowOwner.DebugOwner selected) {
            debug(context, selected.runId(), selected.runCaseId(), true);
            return;
        }
        Long requestId = owner instanceof FileParseFlowOwner.StageOwner stage ? stage.requestId()
                : ((FileParseFlowOwner.UnitOwner) owner).requestId();
        production(context, requestId, true);
        var selected = artifacts.findByRequestId(context.tenantId(), context.appId(), requestId).stream()
                .map(value -> value.artifactId()).distinct().toList();
        bounded(selected.size());
        if (selected.isEmpty()) {
            sources.authorizeHistoricalDiagnosticFactsHttp(context, requestId, List.of(), List.of());
        } else {
            for (int offset = 0; offset < selected.size(); offset += FILE_CHECK_BATCH) {
                sources.authorizeHistoricalDiagnosticFactsHttp(context, requestId,
                        selected.subList(offset, Math.min(selected.size(), offset + FILE_CHECK_BATCH)), List.of());
            }
        }
    }

    @Override public void projection(SecurityContext context,Long requestId,List<Long> profileIds,List<Long> artifactIds,boolean sensitive) {
        production(context,requestId,sensitive);bounded(profileIds.size());bounded(artifactIds.size());
        var selected=sensitive?List.copyOf(artifactIds):List.<Long>of();var profiles=List.copyOf(profileIds);
        if(profiles.size()>10000)throw new IllegalArgumentException("FILE_PARSE_PROJECTION_PROFILE_BUDGET");
        if(selected.isEmpty())sources.authorizeHistoricalDiagnosticFactsHttp(context,requestId,List.of(),profiles);
        else for(int offset=0;offset<selected.size();offset+=FILE_CHECK_BATCH)
            sources.authorizeHistoricalDiagnosticFactsHttp(context,requestId,selected.subList(offset,Math.min(selected.size(),offset+FILE_CHECK_BATCH)),profiles);
    }

    private FileParseDebugOutputService.Material material(SecurityContext context, Long runId, Long runCaseId) {
        FileParseHttpUserContexts.requireSession(context, "FILE_PARSE_FLOW_FORBIDDEN");
        var scope = new FileParseDebugRecords.Scope(context.tenantId(), context.appId());
        var run = debug.findRun(scope, runId).orElseThrow(FileParseFlowCurrentReadAccess::missing);
        if (!scope.equals(run.scope()) || !runId.equals(run.runId())) {
            throw missing();
        }
        var material = outputs.material(run, runCaseId);
        if (!scope.equals(material.item().scope()) || !runId.equals(material.item().runId())
                || !runCaseId.equals(material.item().runCaseId()) || !scope.equals(material.revision().scope())
                || !material.item().revisionId().equals(material.revision().revisionId()) || !scope.equals(material.source().scope())) {
            throw missing();
        }
        return material;
    }

    private static void bounded(int count) {
        if (count > MAXIMUM_SOURCE_FILES) {
            throw new ApplicationException(ErrorType.CONFLICT, "FILE_PARSE_FLOW_SOURCE_BUDGET", "FILE_PARSE_FLOW_SOURCE_BUDGET");
        }
    }

    private static ApplicationException missing() {
        return new ApplicationException(ErrorType.NOT_FOUND, "FILE_PARSE_FLOW_NOT_FOUND", "FILE_PARSE_FLOW_NOT_FOUND");
    }
}
