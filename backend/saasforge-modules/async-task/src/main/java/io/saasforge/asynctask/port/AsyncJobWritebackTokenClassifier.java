package io.saasforge.asynctask.port;

public interface AsyncJobWritebackTokenClassifier {

    AsyncJobWritebackTokenClassification classify(String token);
}
