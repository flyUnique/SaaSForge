package io.saasforge.ocr.port;

import io.saasforge.ocr.domain.OcrExecutionProfile;
import java.util.List;

/** Metadata-only enumeration; actual execution always validates the precise registry selection again. */
@FunctionalInterface
public interface OcrExecutionProfileCatalog {
    List<OcrExecutionProfile> listActive(Long sourceAppId);
}
