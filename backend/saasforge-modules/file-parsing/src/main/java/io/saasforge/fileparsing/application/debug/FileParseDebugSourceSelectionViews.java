package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.List;

/** Metadata choices only. The existing source admission remains the authority for native proof and capture. */
public final class FileParseDebugSourceSelectionViews {
    private FileParseDebugSourceSelectionViews() { }
    public record Root(Long requestId, Long rootUnitId, String rootCode, Long groupId, String groupCode,
            String groupType, int groupOrder, String groupState, Long profileId, Long profileVersionId,
            String profileCode, int profileVersion, String profileContentHash, String businessHandlerCode,
            String unitState, long generation, int attempt, int pageCount, String availability) { }
    public record Roots(Long requestId, Mode mode, List<Root> entries, Long nextAfterId, boolean hasMore,
            boolean requiresAdmission, String availability) {
        public Roots { entries=List.copyOf(entries); }
    }
    public record Page(Long artifactId, FileParseArtifactRole role, Long inputItemId, Integer pageIndex,
            int rootOrder, int groupItemOrder, String groupItemRole, String contentType, String checksumSha256,
            Integer width, Integer height, boolean selectable, String availability) { }
    public record Replay(Long artifactId, FileParseArtifactRole role, Integer pageIndex, String contentType,
            String checksumSha256, Long producerUnitId, String producerCode, String producerState,
            List<Long> pageArtifactIds, boolean coverageTruncated, boolean selectable, String availability) {
        public Replay { pageArtifactIds=List.copyOf(pageArtifactIds); }
    }
    public record Items(Root root, Mode mode, List<Page> pages, Integer nextPageOffset, boolean hasMorePages,
            List<Replay> replay, Long nextReplayAfterId, boolean hasMoreReplay, boolean requiresAdmission,
            String availability) {
        public Items { pages=List.copyOf(pages); replay=List.copyOf(replay); }
    }
    public static void page(long cursor,int limit) {
        if (cursor<0 || limit<1 || limit>100) throw new IllegalArgumentException("FILE_PARSE_DEBUG_CATALOG_PAGE_INVALID");
    }
}
