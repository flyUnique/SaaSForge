package io.saasforge.fileparsing.application.source;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.application.request.FileParseBusinessSubmissionService;
import io.saasforge.fileparsing.application.request.SubmitBusinessFileParseCommand;
import io.saasforge.fileparsing.application.request.SubmitFileParseInputItemCommand;
import io.saasforge.fileparsing.application.request.SubmitFileParseRequestResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.CreateFileParseSourceInputCommand;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseSourceIntakePort;
import io.saasforge.fileparsing.port.FileParseUrlDownloader;
import java.util.List;
import java.util.Objects;

/** Network acquisition happens before existing transactional submission; retries use the persisted business-bound File. */
public final class FileParseUrlSubmissionService {
    private final FileParseProfileRepository profiles;
    private final FileParseBusinessHandlerRegistry handlers;
    private final FileParseSourceIntakePort sources;
    private final FileParseUrlDownloader downloader;
    private final FileParseBusinessSubmissionService submissions;
    public FileParseUrlSubmissionService(FileParseProfileRepository profiles, FileParseBusinessHandlerRegistry handlers,
            FileParseSourceIntakePort sources, FileParseUrlDownloader downloader, FileParseBusinessSubmissionService submissions) {
        this.profiles = Objects.requireNonNull(profiles); this.handlers = Objects.requireNonNull(handlers);
        this.sources = Objects.requireNonNull(sources); this.downloader = Objects.requireNonNull(downloader);
        this.submissions = Objects.requireNonNull(submissions);
    }
    public SubmitFileParseRequestResult submit(SubmitUrlFileParseCommand command) {
        Objects.requireNonNull(command);
        var context = command.context();
        var profile = profiles.findCurrentPublishedVersion(context.appId(), command.profileCode())
                .orElseThrow(() -> new IllegalArgumentException("published source intake profile is unavailable"));
        var handler = handlers.require(profile.businessHandlerCode());
        var businessContext = new FileParseBusinessContext(context.appId(), context.tenantId(), context.actor().actorId(),
                context.sessionId().toString(), context.traceId());
        // Always require access here too, even if a handler overrides the source-binding extension.
        handler.requireAccess(businessContext, command.businessReference(), FileParseBusinessAction.OPERATE);
        var binding = Objects.requireNonNull(handler.authorizeSourceImport(businessContext, command.businessReference()), "source binding is required");
        if (!binding.bizType().equals(command.businessReference().bizType()) || !binding.bizId().equals(command.businessReference().bizId())) {
            throw new IllegalArgumentException("source import binding must match authorized business reference");
        }
        String sourceKey = "file-parse-url:" + Sha256Digests.framed(context.appId().toString(), context.tenantId().toString(),
                context.actor().actorType().name(), context.actor().actorId().toString(), command.profileCode(),
                command.businessReference().bizType(), command.businessReference().bizId(), command.idempotencyKey());
        var source = sources.findExisting(context, binding, sourceKey).orElseGet(() -> {
            var content = downloader.download(command.sourceUrl());
            return sources.create(new CreateFileParseSourceInputCommand(context, binding, command.safeFilename(), content.contentType(),
                    content.bytes().length, Sha256Digests.bytes(content.bytes()), sourceKey, content.bytes()));
        });
        return submissions.submit(new SubmitBusinessFileParseCommand(context, command.profileCode(), List.of(
                new SubmitFileParseInputItemCommand(source.fileCode(), null, source.safeFilename(), source.contentType(),
                        source.sizeBytes(), source.checksumSha256(), 0, FileParseInputSourceKind.UPLOAD_FILE, binding)),
                command.businessReference(), command.idempotencyKey()));
    }
}
