package io.saasforge.fileparsing.application.delivery;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;

import java.util.Optional;

/** The application installs its persisted credential and execution authority here. */
public interface FileParseDeliveryCredentials {
    int MINIMUM_SIGNING_KEY_BYTES = 16;

    Optional<FileParseDeliveryJobPayload.Admission> admit(FileParseDeliverySubscription subscription, FileParseCompletionFact.Kind eventKind);

    Lease open(AsyncJob job, FileParseDeliverySubscription subscription, FileParseDeliveryJobPayload.Admission accepted);

    interface Lease extends AutoCloseable {
        /** Returns a caller-owned copy that the caller must clear. */
        byte[] signingKey();
        void consumePermit();
        @Override void close();
    }
}
