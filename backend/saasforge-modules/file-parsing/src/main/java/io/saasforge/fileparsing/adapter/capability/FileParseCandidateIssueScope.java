package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.business.FileParseCandidateDraft;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;

import java.util.List;
import java.util.Set;

/** Resolves existing workspace issue ownership without changing immutable issue records. */
final class FileParseCandidateIssueScope {

    private static final Set<String> BUSINESS_ISSUE_SOURCES = Set.of(
            "file-parse-stage:business_match", "file-parse-stage:business_validate");

    private FileParseCandidateIssueScope() {
    }

    static boolean appliesTo(
            FileParseIssue issue,
            int index,
            FileParseCandidateDraft candidate,
            List<FileParseCandidateDraft> candidates
    ) {
        // Existing candidate/artifact references cannot identify a newly built candidate reliably.
        if (issue.candidateItemId() != null || issue.artifactId() != null) {
            return true;
        }
        if (issue.groupId() != null) {
            boolean knownGroup = candidates.stream().anyMatch(item -> issue.groupId().equals(item.groupId()));
            Long currentGroup = candidate.groupId();
            // Missing candidate ownership is not proof that it is outside the affected group.
            if (!knownGroup || currentGroup == null) {
                return true;
            }
            if (!issue.groupId().equals(currentGroup)) {
                return false;
            }
        }
        // privateDetailRef is a JSON Pointer only for business-handler issues. Other refs are opaque.
        if (issue.raisedByRef() == null
                || !BUSINESS_ISSUE_SOURCES.contains(issue.raisedByRef()) || issue.privateDetailRef() == null) {
            return true;
        }
        String pointer = candidate.sourcePointer();
        if ("/".equals(pointer)) {
            return true;
        }
        String path = issue.privateDetailRef();
        boolean owned = path.equals(pointer) || path.startsWith(pointer + "/");
        boolean knownPointer = candidates.stream().anyMatch(item -> path.equals(item.sourcePointer())
                || path.startsWith(item.sourcePointer() + "/"));
        return !knownPointer || owned;
    }
}
