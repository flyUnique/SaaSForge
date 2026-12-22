package io.saasforge.fileparsing.application.scheduling;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.pipeline.FileParsePipelineJobPayload;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseMediaIdentityAcceptanceTest {
    @Test void oldStoredPayloadIsNeverBackfilledAndOnlyScopedNewAcceptanceCanDispatch() {
        var requests=mock(FileParseRequestRepository.class); var jobs=mock(AsyncJobRepository.class); var request=mock(FileParseRequestSnapshot.class);
        when(requests.findSnapshotById(7L,10L,100L)).thenReturn(Optional.of(request));
        when(request.asyncJobId()).thenReturn(200L); when(request.profileVersionId()).thenReturn(300L); when(request.inputDigest()).thenReturn("digest");
        var oldPayload=new FileParsePipelineJobPayload(100L,"profile",300L,1,"handler","file","digest","GENERIC","source").toMap();
        var old=AsyncJob.create(new SubmitAsyncJobCommand(7L,10L,FileParseRequestSubmissionService.JOB_TYPE,"GENERIC","source",oldPayload,3,"old",AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(10)),200L,AsyncJobRequester.system(),null,Instant.EPOCH);
        when(jobs.findById(7L,10L,200L)).thenReturn(Optional.of(old));
        var guard=new FileParseMediaIdentityAcceptance(requests,jobs);
        assertThatThrownBy(() -> guard.requireAccepted(7L,10L,100L)).hasMessage("MEDIA_IDENTITY_RECONCILIATION_REQUIRED");
        assertThat(old.payload()).doesNotContainKey(FileParseMediaIdentityAcceptance.PAYLOAD_KEY);
        var current=new HashMap<String,Object>(oldPayload); current.put(FileParseMediaIdentityAcceptance.PAYLOAD_KEY,1);
        var accepted=AsyncJob.create(new SubmitAsyncJobCommand(7L,10L,FileParseRequestSubmissionService.JOB_TYPE,"GENERIC","source",current,3,"new",AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(10)),200L,AsyncJobRequester.system(),null,Instant.EPOCH);
        when(jobs.findById(7L,10L,200L)).thenReturn(Optional.of(accepted));
        guard.requireAccepted(7L,10L,100L);
        assertThatThrownBy(() -> guard.requireAccepted(7L,20L,100L)).hasMessage("MEDIA_IDENTITY_RECONCILIATION_REQUIRED");
    }
}
