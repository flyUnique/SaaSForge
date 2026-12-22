package io.saasforge.ocr.domain;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.common.persistence.DatabaseTimestampPrecision;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/** Exact generic native OCR source. The owning caller supplies verified scope rather than a fictitious OCR task. */
public record OcrNativeRecognitionCall(Long tenantId,Long sourceAppId,String callIdentity,String inputDigest,Instant deadline,
        Origin origin,Source source,Target target) {
    public OcrNativeRecognitionCall {
        positive(tenantId);positive(sourceAppId);Objects.requireNonNull(origin);Objects.requireNonNull(source);Objects.requireNonNull(target);
        if(callIdentity==null || !callIdentity.matches("[A-Za-z0-9:._-]{1,200}"))throw invalid();hash(inputDigest);
        deadline=DatabaseTimestampPrecision.microseconds(Objects.requireNonNull(deadline));
        if(!sourceAppId.equals(target.executionProfile().sourceAppId()))throw invalid();
    }
    public record Origin(Long jobId,int jobAttempt,String executionReference,AsyncJobRequester requestedBy) {
        public Origin {
            positive(jobId);Objects.requireNonNull(requestedBy);
            if(jobAttempt<1 || executionReference==null || executionReference.isBlank() || executionReference.length()>200
                    || !executionReference.equals(executionReference.trim()) || requestedBy.actorType()==io.saasforge.security.PrincipalType.ANONYMOUS)
                throw invalid();
        }
    }
    public record Source(String fileCode,String checksumSha256,String contentType,Integer width,Integer height) {
        public Source {
            if(fileCode==null || fileCode.isBlank() || fileCode.length()>128 || !fileCode.equals(fileCode.trim())
                    || !Set.of("image/jpeg","image/png","image/webp").contains(contentType) || (width==null)!=(height==null)
                    || width!=null && (width<1 || height<1 || Math.multiplyExact((long)width,height)>100000000))throw invalid();
            hash(checksumSha256);
        }
    }
    public record Target(OcrRecognitionType recognitionType,OcrExecutionProfile executionProfile,String providerBindingDigest) {
        public Target {Objects.requireNonNull(recognitionType);Objects.requireNonNull(executionProfile);hash(providerBindingDigest);}
        public String bindingDigest() {return Sha256Digests.framed(recognitionType.name(),executionProfile.digest(),providerBindingDigest);}
    }
    public String digest() {
        return Sha256Digests.bytes(JsonContractSupport.canonicalJson(JsonContractSupport.strictMapper().valueToTree(this)).getBytes(StandardCharsets.UTF_8));
    }
    private static void positive(Long id) {if(id==null || id<1)throw invalid();}
    private static void hash(String value) {if(value==null || !value.matches("[a-f0-9]{64}"))throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("OCR_NATIVE_CALL_CONTRACT_INVALID");}
}
