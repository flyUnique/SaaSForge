package io.saasforge.ocr.application;

import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** One actual provider call, with its raw return durably owned before any caller-side projection. */
public final class NativeOcrRecognitionService {
    public static final class Attempt implements io.saasforge.common.http.ProviderHttpCredentials.Attempt {
        private final OcrNativeRecognitionRepository.Fact fact;
        private Attempt(OcrNativeRecognitionRepository.Fact fact) { this.fact = fact; }
        public OcrNativeRecognitionRepository.Fact fact() { return fact; }
        @Override public Long sourceAppId() { return fact.call().sourceAppId(); }
        @Override public Long tenantId() { return fact.call().tenantId(); }
        @Override public java.time.Instant deadline() { return fact.call().deadline(); }
    }

    private final OcrNativeRecognitionRepository repository;
    private final SynchronousOcrRecognitionService synchronous;
    public NativeOcrRecognitionService(OcrNativeRecognitionRepository repository,SynchronousOcrRecognitionService synchronous) {
        this.repository=Objects.requireNonNull(repository);this.synchronous=Objects.requireNonNull(synchronous);
    }
    public OcrNativeRecognitionRepository.Fact dispatch(OcrNativeRecognitionRepository.Fact original,Supplier<SynchronousOcrCommand> source) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("OCR_NATIVE_IO_IN_TRANSACTION");
        if(!repository.claim(original))return required(original);
        SynchronousOcrCommand command;
        try {
            command=Objects.requireNonNull(source.get());var call=original.call();var expected=call.source();
            if(command.recognitionType()!=call.target().recognitionType() || !Objects.equals(command.executionProfile(),call.target().executionProfile())
                    || !Objects.equals(command.providerCode(),call.target().executionProfile().providerCode()) || !expected.contentType().equals(command.contentType())
                    || !Objects.equals(expected.width(),command.imageWidth()) || !Objects.equals(expected.height(),command.imageHeight())) {
                repository.knownFailure(original,"OCR_NATIVE_SOURCE_OR_TARGET_DRIFT",false);return required(original);
            }
        } catch(RuntimeException rejected) {
            repository.knownFailure(original,"OCR_NATIVE_PRE_DISPATCH_REJECTED",false);return required(original);
        }
        try {
            var returned=synchronous.recognize(command.withAttempt(new Attempt(original)));
            // A local acceptance/projection failure cannot undo this provider-owned raw fact.
            repository.returned(original,returned);
        } catch(OcrCapabilityException failure) {
            if(failure.outcomeKnown())repository.knownFailure(original,safe(failure.errorCode()),failure.retryable());
            else repository.unknown(original,safe(failure.errorCode()));
        } catch(RuntimeException failure) {
            repository.unknown(original,"OCR_NATIVE_OUTCOME_UNCONFIRMED");
        }
        return required(original);
    }
    private OcrNativeRecognitionRepository.Fact required(OcrNativeRecognitionRepository.Fact original) {
        var current=repository.find(original.call().tenantId(),original.call().sourceAppId(),original.id()).orElseThrow();
        if(!current.call().equals(original.call()) || !current.producerToken().equals(original.producerToken()))throw new IllegalStateException("OCR_NATIVE_ORIGIN_DRIFT");
        return current;
    }
    private static String safe(String code) {return code!=null && code.matches("[A-Z][A-Z0-9_]{0,127}")?code:"OCR_NATIVE_OUTCOME_UNCONFIRMED";}
}
