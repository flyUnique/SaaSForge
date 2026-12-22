package io.saasforge.ai.core;

import io.saasforge.ai.port.AiContentPartType;
import io.saasforge.ai.port.AiMessageRole;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.ai.port.AiVerifiedMediaIdentity;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.common.persistence.DatabaseTimestampPrecision;
import io.saasforge.security.PrincipalType;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** Immutable native model coordinates. Request bodies remain in the owning AI request payload. */
public record AiNativeModelCall(Long tenantId,Long sourceAppId,String callIdentity,String inputDigest,String requestDigest,
        Instant deadline,Origin origin,Target target,List<Media> media) {
    public AiNativeModelCall {
        positive(tenantId);positive(sourceAppId);Objects.requireNonNull(origin);Objects.requireNonNull(target);
        require(callIdentity!=null && callIdentity.matches("[A-Za-z0-9:._-]{1,200}"));hash(inputDigest);hash(requestDigest);
        deadline=DatabaseTimestampPrecision.microseconds(Objects.requireNonNull(deadline));media=List.copyOf(media);
        require(media.size()<=10000);
        var positions=new java.util.HashSet<String>();
        for(var item:media)require(positions.add(item.position()) && item.identity().sourceAppId().equals(sourceAppId) && item.identity().tenantId().equals(tenantId));
    }
    public record Origin(Long jobId,int jobAttempt,String executionReference,AsyncJobRequester requestedBy) {
        public Origin {
            positive(jobId);Objects.requireNonNull(requestedBy);
            require(jobAttempt>0 && executionReference!=null && !executionReference.isBlank() && executionReference.length()<=200
                    && executionReference.equals(executionReference.trim()) && requestedBy.actorType()!=PrincipalType.ANONYMOUS);
        }
    }
    public record Target(String profileVersion,AiModelProfile profile,String providerBindingDigest) {
        public Target {require(profileVersion!=null && profileVersion.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}"));Objects.requireNonNull(profile);hash(providerBindingDigest);}
        public String bindingDigest() {return Sha256Digests.framed(profileVersion,canonical(profile),providerBindingDigest);}
    }
    public record Media(int messageIndex,int partIndex,AiVerifiedMediaIdentity identity) {
        public Media {
            Objects.requireNonNull(identity);require(messageIndex>=0 && partIndex>=0 && (identity.width()==null)==(identity.height()==null)
                    && (identity.width()==null || Math.multiplyExact((long)identity.width(),identity.height())<=100000000));
        }
        public String position() {return messageIndex+":"+partIndex;}
    }
    public void validateRequest(AiModelRequest request) {
        require(requestDigest.equals(requestDigest(request)) && request.invocationContext()!=null
                && sourceAppId.equals(request.invocationContext().sourceAppId()) && tenantId.equals(request.invocationContext().tenantId())
                && request.modelProfileCode().equals(target.profile().code()) && request.modelName().equals(target.profile().modelName())
                && request.maxOutputTokens()<=target.profile().maxOutputTokens() && request.tools().isEmpty() && request.toolChoiceMode()==AiToolChoiceMode.NONE
                && request.timeout().compareTo(java.time.Duration.ofHours(24))<=0);
        var positions=new HashMap<String,Media>();media.forEach(value -> positions.put(value.position(),value));int images=0;
        for(int m=0;m<request.messages().size();m++) {
            var message=request.messages().get(m);require(message.role()!=AiMessageRole.TOOL);
            for(int p=0;p<message.contentParts().size();p++) {
                var part=message.contentParts().get(p);var expected=positions.get(m+":"+p);
                require(part.type()!=AiContentPartType.FILE_URL);
                if(part.type()==AiContentPartType.IMAGE_URL) {
                    images++;require(expected!=null && expected.identity().semanticReference().equals(part.url()) && target.profile().inputModalities().contains(AiInputModality.IMAGE));
                } else require(expected==null);
            }
        }
        require(images==media.size());
    }
    public String canonicalSnapshot() {return canonical(this);}
    public String digest() {return Sha256Digests.bytes(canonicalSnapshot().getBytes(StandardCharsets.UTF_8));}
    public static String requestDigest(AiModelRequest request) {return Sha256Digests.bytes(canonical(request).getBytes(StandardCharsets.UTF_8));}
    private static String canonical(Object value) {
        var mapper=JsonContractSupport.strictMapper();var tree=mapper.valueToTree(value);
        tools.jackson.databind.JsonNode profile=value instanceof AiModelProfile?tree:
                value instanceof AiNativeModelCall?tree.path("target").path("profile"):null;
        if(profile!=null) {
            var ordered=mapper.createArrayNode();
            java.util.stream.StreamSupport.stream(profile.path("inputModalities").spliterator(),false)
                    .map(tools.jackson.databind.JsonNode::textValue).sorted().forEach(ordered::add);
            ((tools.jackson.databind.node.ObjectNode)profile).set("inputModalities",ordered);
        }
        return JsonContractSupport.canonicalJson(tree);
    }
    private static void positive(Long value) {require(value!=null && value>0);}
    private static void hash(String value) {require(value!=null && value.matches("[a-f0-9]{64}"));}
    private static void require(boolean valid) {if(!valid)throw new IllegalArgumentException("AI_NATIVE_CALL_CONTRACT_INVALID");}
}
