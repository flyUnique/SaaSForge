package io.saasforge.contract.port;

import io.saasforge.document.domain.DocumentTemplateView;
import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.security.AppContext;

import java.time.Instant;
import java.util.Objects;

/** The original running generation attempt and its published template file. */
public record FormalContractSourceProof(Owner owner, Long revisionId, Long mappingId, DocumentTemplateView template)
        implements SystemFileStorageProof {

    public static final String PURPOSE = "contract_generate_document_source";

    public FormalContractSourceProof {
        Objects.requireNonNull(owner);
        Objects.requireNonNull(revisionId);
        Objects.requireNonNull(mappingId);
        Objects.requireNonNull(template);
    }

    public String reference() {
        return "contract-generate-job:" + owner.attempt().jobId() + ":" + owner.attempt().number();
    }

    public record Owner(AppContext app, Long tenantId, Long instanceId, long instanceVersion,
            Long templateId, Long templateVersionId, Attempt attempt) {

        public Owner {
            Objects.requireNonNull(app);
            Objects.requireNonNull(tenantId);
            Objects.requireNonNull(instanceId);
            Objects.requireNonNull(templateId);
            Objects.requireNonNull(templateVersionId);
            Objects.requireNonNull(attempt);
        }
    }

    public record Attempt(Long jobId, int number, Instant startedAt) {
        public Attempt {
            if (jobId == null || jobId < 1 || number < 1 || startedAt == null) {
                throw new IllegalArgumentException("Invalid Contract generation Job attempt");
            }
        }
    }
}
