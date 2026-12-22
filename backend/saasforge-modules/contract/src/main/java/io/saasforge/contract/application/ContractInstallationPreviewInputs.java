package io.saasforge.contract.application;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.security.SecurityContext;
import java.util.Objects;

/** One framed native input contract for submission, execution and proof consumption. */
public final class ContractInstallationPreviewInputs {
    private ContractInstallationPreviewInputs() { }
    public static String calculate(SecurityContext original,Long candidateId,io.saasforge.contract.port.ContractInstallationPreviewRepository.Purpose purpose,
            Long targetVersionId,Long publicationActionId,String baseline,String content,String dependencies) {
        Objects.requireNonNull(original);
        if (candidateId==null || candidateId<=0 || original.sessionId()==null || original.actor().actorId()==null)
            throw new IllegalArgumentException("Actual original preview requester required");
        Objects.requireNonNull(purpose);Objects.requireNonNull(targetVersionId);
        return Sha256Digests.framed(candidateId.toString(),purpose.name(),targetVersionId.toString(),publicationActionId==null?"NONE":publicationActionId.toString(),
                baseline,content,dependencies,original.appId().toString(),original.tenantId().toString(),
                original.actor().actorId().toString(),original.sessionId().toString());
    }
}
