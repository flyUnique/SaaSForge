package io.saasforge.fileparsing.core.debug;

import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import java.util.Objects;

/** Actual media dimensions and coordinate anchor, independent of the retained original source File. */
public record FileParseDebugMedia(String contentType,Integer width,Integer height,Frame frame) {
    public enum FrameKind { SOURCE_ARTIFACT, PDF_PAGE, SELF_FILE, NATIVE_FILE }
    public record Frame(FrameKind kind,Long fileId,Integer pageIndex) {
        public Frame {
            Objects.requireNonNull(kind);
            if((kind==FrameKind.NATIVE_FILE)!=(fileId!=null) || fileId!=null && fileId<1
                    || (kind==FrameKind.PDF_PAGE)!=(pageIndex!=null) || pageIndex!=null && (pageIndex<0 || pageIndex>=10000))throw invalid();
        }
    }
    public FileParseDebugMedia {
        if(contentType==null || !java.util.Set.of("application/pdf","image/jpeg","image/png","image/webp","text/plain","application/json","text/csv").contains(contentType))throw invalid();
        if(contentType.startsWith("image/")) {
            if(width==null || height==null || width<1 || height<1 || (long)width*height>100000000 || frame==null)throw invalid();
        } else if(width!=null || height!=null || frame!=null)throw invalid();
    }
    public void requireCompatible(Role role,FileParseAffineGeometry geometry) {
        if(!role.contentType().equals(contentType))throw invalid();
        if(role.image()) {
            if(geometry==null && frame.kind()!=FrameKind.SELF_FILE || geometry!=null && (frame.kind()==FrameKind.SELF_FILE
                    || geometry.outputWidth()!=width || geometry.outputHeight()!=height))throw invalid();
        } else if(geometry!=null && role!=Role.OCR_RAW && role!=Role.AI_RAW && role!=Role.EVIDENCE && role!=Role.EXTRACTED_JSON)throw invalid();
    }
    public Long coordinateFileId(Long actualFileId) {
        return frame==null?null:frame.kind()==FrameKind.SELF_FILE?Objects.requireNonNull(actualFileId):frame.fileId();
    }
    public Frame childFrame(Long actualFileId) {
        if(frame==null)throw invalid();
        return frame.kind()==FrameKind.SELF_FILE?new Frame(FrameKind.NATIVE_FILE,actualFileId,null):frame;
    }
    /** Existing affine facts already carry real dimensions; no geometry is invented for newly copied images. */
    public static FileParseDebugMedia from(Role role,FileParseAffineGeometry geometry) {
        if(!role.image())return new FileParseDebugMedia(role.contentType(),null,null,null);
        if(geometry==null)throw invalid();
        return new FileParseDebugMedia(role.contentType(),geometry.outputWidth(),geometry.outputHeight(),new Frame(FrameKind.SOURCE_ARTIFACT,null,null));
    }
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("DEBUG_MEDIA_FRAME_INVALID");}
}
