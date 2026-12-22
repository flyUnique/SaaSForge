package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;

public interface FileParseRemoteStageDispatchSubmitter {

    void submit(AsyncJob sourceJob, FileParseStageReceiptSnapshot receipt);
}
