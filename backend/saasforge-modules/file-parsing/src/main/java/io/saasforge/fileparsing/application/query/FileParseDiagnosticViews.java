package io.saasforge.fileparsing.application.query;

import io.saasforge.fileparsing.core.layout.LayoutDiagnostics;
import io.saasforge.fileparsing.core.layout.OcrLayoutBounds;
import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import java.time.Instant;
import java.util.List;

/** Explicit safe HTTP facts. Arbitrary source bodies and frozen definitions are deliberately separate. */
public final class FileParseDiagnosticViews {
    private FileParseDiagnosticViews() { }
    public record Filter(int offset, int limit, String rulePath, String pageId, LayoutDiagnostics.Layer layer,
            String ruleDigest,Long originalArtifactId,Integer originalPageIndex,String rootCode,String location) {
        public Filter {
            if (offset < 0 || offset > 1000 || limit < 1 || limit > 100 || rulePath != null && !rulePath.matches("/(fields|tables)/[0-9]{1,3}")
                    || pageId != null && (pageId.length() > 200 || pageId.chars().anyMatch(Character::isISOControl)))
                throw new IllegalArgumentException("FILE_PARSE_DIAGNOSTIC_FILTER_INVALID");
            if(ruleDigest!=null && !ruleDigest.matches("[0-9a-f]{64}") || originalArtifactId!=null && originalArtifactId<1
                    || originalPageIndex!=null && (originalPageIndex<0 || originalPageIndex>20_000)
                    || invalidFilterText(rootCode) || invalidFilterText(location)) throw new IllegalArgumentException("FILE_PARSE_DIAGNOSTIC_FILTER_INVALID");
        }
        public Filter(int offset,int limit,String rulePath,String pageId,LayoutDiagnostics.Layer layer) {
            this(offset,limit,rulePath,pageId,layer,null,null,null,null,null);
        }
        public static Filter first() { return new Filter(0,100,null,null,null); }
    }
    private static boolean invalidFilterText(String value) { return value!=null && (value.isBlank() || value.length()>256 || value.chars().anyMatch(Character::isISOControl)); }
    public record Point(double x, double y) { }
    public record Step(String kind, Long sourceArtifactId, Long artifactId, Long technicalFileId, String sourceDigest,
            String outputDigest, String recipeDigest, Integer pageIndex, FileParseAffineGeometry outputToSource) { }
    public record Geometry(String space, Long artifactId, Integer pageIndex, Integer width, Integer height,
            List<Point> polygon, List<Step> chain, String unlocatableReason) {
        public Geometry { polygon = List.copyOf(polygon); chain = List.copyOf(chain); }
    }
    public record Entry(Long evidenceArtifactId, Long sourceArtifactId, Long rawArtifactId, Long debugRawFileId,
            String rulePath, String ruleDigest, String target, LayoutDiagnostics.Layer layer, LayoutDiagnostics.Reason reason,
            String pageId, Integer frameIndex, String blockId, String providerPath, OcrLayoutBounds inputBounds, Geometry geometry,
            String rootCode, String location, String state, String errorCode) { }
    public record Context(String rootCode,String location,String state,String errorCode,Long unitId,Long generation,int attempt) { }
    public record Page(int version, String schema, List<Entry> entries, int offset, int limit, boolean hasMore,
            boolean truncated, List<String> truncatedRules,List<Context> contexts) {
        public Page { entries = List.copyOf(entries); truncatedRules = List.copyOf(truncatedRules); contexts = List.copyOf(contexts); }
        public Page(int version,String schema,List<Entry> entries,int offset,int limit,boolean hasMore,boolean truncated,List<String> truncatedRules) {
            this(version,schema,entries,offset,limit,hasMore,truncated,truncatedRules,List.of());
        }
    }
    public record Body(String contentType,byte[] bytes) {
        public Body { if(bytes==null || bytes.length>20*1024*1024) throw new IllegalArgumentException("diagnostic body limit exceeded"); bytes=bytes.clone(); }
        @Override public byte[] bytes() { return bytes.clone(); }
    }
    public record FailureHistory(List<io.saasforge.fileparsing.core.flow.FileParseFailedDiagnosticEvidence> entries, Long nextAfterId, boolean hasMore) {
        public FailureHistory { entries = List.copyOf(entries); }
    }
    public record TimelinePage(List<Timeline> entries,int offset,int limit,boolean hasMore,boolean truncated) {
        public TimelinePage { entries = List.copyOf(entries); }
    }
    public static void requireTimelinePage(int offset,int limit) {
        if(offset<0 || offset>1000 || limit<1 || limit>100) throw new IllegalArgumentException("invalid timeline page");
    }
    public static TimelinePage timelinePage(List<Timeline> values,int offset,int limit) {
        requireTimelinePage(offset,limit);
        int size=Math.min(values.size(),1000),start=Math.min(offset,size),end=Math.min(start+limit,size);
        boolean truncated=values.size()>1000 || values.stream().filter(value -> value.kind().equals("OCR_CALL")).count()>=1000;
        return new TimelinePage(values.subList(start,end),offset,limit,end<size,truncated);
    }
    public record Timeline(String kind, Long id, String code, String state, int attempt, String classification,
            String errorCode, Instant at, Instant nextRunAt, Long relatedId, String inputDigest, String strategyCode,Long nativeFileId) {
        public Timeline(String kind,Long id,String code,String state,int attempt,String classification,String errorCode,Instant at,Instant nextRunAt,Long relatedId,String inputDigest,String strategyCode) {
            this(kind,id,code,state,attempt,classification,errorCode,at,nextRunAt,relatedId,inputDigest,strategyCode,null);
        }
    }
}
