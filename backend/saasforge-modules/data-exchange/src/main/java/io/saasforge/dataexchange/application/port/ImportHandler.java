package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.application.importing.ImportBatch;
import io.saasforge.dataexchange.application.importing.ImportBatchApplyResult;
import io.saasforge.dataexchange.application.importing.ImportBatchValidationResult;
import io.saasforge.dataexchange.application.importing.ImportContext;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;

import java.util.Set;

public interface ImportHandler {

    String handlerCode();

    /** Explicit deployed contract revision; changes when Schema, validation or commit semantics change. */
    String contractVersion();

    Set<ImportCommitMode> supportedCommitModes();

    ImportBatchValidationResult validateBatch(ImportContext context, ImportBatch batch);

    ImportBatchApplyResult applyBatch(ImportContext context, ImportBatch batch);
}
