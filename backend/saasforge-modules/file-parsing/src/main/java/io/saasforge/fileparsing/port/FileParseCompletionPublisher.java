package io.saasforge.fileparsing.port;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
public interface FileParseCompletionPublisher {
    void publish(FileParseCompletionFact fact);
}
