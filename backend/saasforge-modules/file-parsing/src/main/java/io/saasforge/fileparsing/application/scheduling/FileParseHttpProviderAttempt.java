package io.saasforge.fileparsing.application.scheduling;

import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall;
import io.saasforge.fileparsing.core.stage.FormalFileParseAiSource;

import java.time.Instant;

/** Proof issued only after the File Parse owner and provider resource permits are acquired. */
public final class FileParseHttpProviderAttempt implements ProviderHttpCredentials.Attempt {
    private final FileParseResourcePermit permit;
    private final String kind;
    private final String provider;
    private final String profile;
    private final String target;
    private final int jobAttempt;
    private final FileParseDebugOcrCall ocrIntent;
    private final FileParseNativeOcrSource nativeOcrSource;
    private final FormalFileParseAiSource formalAiSource;

    FileParseHttpProviderAttempt(FileParseResourcePermit permit, String kind, String provider, String profile, String target, int jobAttempt) {
        this(permit, kind, provider, profile, target, jobAttempt, null, null, null);
    }

    private FileParseHttpProviderAttempt(FileParseResourcePermit permit, String kind, String provider, String profile,
            String target, int jobAttempt, FileParseDebugOcrCall ocrIntent, FileParseNativeOcrSource nativeOcrSource,
            FormalFileParseAiSource formalAiSource) {
        this.permit = permit;
        this.kind = kind;
        this.provider = provider;
        this.profile = profile;
        this.target = target;
        this.jobAttempt = jobAttempt;
        this.ocrIntent = ocrIntent;
        this.nativeOcrSource = nativeOcrSource;
        this.formalAiSource = formalAiSource;
    }

    @Override public Long sourceAppId() { return permit.context().sourceAppId(); }
    @Override public Long tenantId() { return permit.context().tenantId(); }
    @Override public Instant deadline() { return permit.deadline(); }
    public FileParseResourcePermit permit() { return permit; }
    public String kind() { return kind; }
    public String provider() { return provider; }
    public String profile() { return profile; }
    public String target() { return target; }
    public int jobAttempt() { return jobAttempt; }
    public FileParseDebugOcrCall ocrIntent() { return ocrIntent; }

    public FileParseHttpProviderAttempt withOcrIntent(FileParseDebugOcrCall intent) {
        return new FileParseHttpProviderAttempt(permit, kind, provider, profile, target, jobAttempt, intent, nativeOcrSource, formalAiSource);
    }

    public FileParseNativeOcrSource nativeOcrSource() { return nativeOcrSource; }

    public FileParseHttpProviderAttempt withNativeOcrSource(FileParseNativeOcrSource source) {
        if (source == null) return this;
        return new FileParseHttpProviderAttempt(permit, kind, provider, profile, target, jobAttempt, ocrIntent, source, formalAiSource);
    }

    public FormalFileParseAiSource formalAiSource() { return formalAiSource; }

    public FileParseHttpProviderAttempt withFormalAiSource(FormalFileParseAiSource source) {
        return new FileParseHttpProviderAttempt(permit, kind, provider, profile, target, jobAttempt, ocrIntent, nativeOcrSource, source);
    }
}
