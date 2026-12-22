package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;

/** Conservative reservations survive failures; accepted reuse must not reserve a second evaluation. */
public final class FileParseFlowBudgetService {
    private final FileParseFlowRunRepository runs;
    public FileParseFlowBudgetService(FileParseFlowRunRepository runs) { this.runs=java.util.Objects.requireNonNull(runs); }
    public FileParseFlowRuntimeRecords.Budget reserve(FileParseFlowOwner owner,FileParseFlowRuntimeRecords.Budget delta) { return runs.reserve(owner,delta); }
}
