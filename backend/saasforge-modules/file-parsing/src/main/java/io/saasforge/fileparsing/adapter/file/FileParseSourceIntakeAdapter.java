package io.saasforge.fileparsing.adapter.file;

import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.port.FileRepository;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.port.CreateFileParseSourceInputCommand;
import io.saasforge.fileparsing.port.DescribeFileParseSourceInputCommand;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseSourceInputDescriptor;
import io.saasforge.fileparsing.port.FileParseSourceIntakePort;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;
import java.util.Objects;
import java.util.Optional;

public class FileParseSourceIntakeAdapter implements FileParseSourceIntakePort {
    private final FileApplicationService files;
    private final FileParseInputBindingPort bindings;
    private final FileRepository repository;
    public FileParseSourceIntakeAdapter(FileApplicationService files, FileParseInputBindingPort bindings, FileRepository repository) {
        this.files = Objects.requireNonNull(files); this.bindings = Objects.requireNonNull(bindings);
        this.repository = Objects.requireNonNull(repository);
    }
    @Override public Optional<FileParseSourceInputDescriptor> findExisting(SecurityContext context,
            FileParseSourceBinding binding, String idempotencyKey) {
        return files.findAvailableByIdempotencyKey(context, idempotencyKey).map(asset -> bindings.describeSourceInput(
                new DescribeFileParseSourceInputCommand(context.tenantId(), context.appId(), asset.fileCode(), binding)));
    }
    @Override @Transactional
    public FileParseSourceInputDescriptor create(CreateFileParseSourceInputCommand command) {
        repository.lockActiveRole(command.context().tenantId(), command.context().appId(), command.sourceBinding().bizType(),
                command.sourceBinding().bizId(), command.sourceBinding().bizRole());
        return findExisting(command.context(), command.sourceBinding(), command.idempotencyKey())
                .orElseGet(() -> bindings.createSourceInput(command));
    }
}
