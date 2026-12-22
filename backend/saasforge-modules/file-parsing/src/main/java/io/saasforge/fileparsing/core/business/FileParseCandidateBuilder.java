package io.saasforge.fileparsing.core.business;

import java.util.List;

public interface FileParseCandidateBuilder {

    default List<FileParseCandidateDraft> buildCandidates(FileParseCandidateContext context) {
        return List.of(new FileParseCandidateDraft(
                "candidate",
                context.identity().groupId(),
                context.sourceCandidate(),
                "/",
                context.identity().availableSourceReferences()
        ));
    }
}
