package io.saasforge.app.web.support;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Reject former metadata selectors instead of accepting ambiguous current and legacy inputs. */
public interface MetadataScopeQueryContract {

    @ModelAttribute
    default void requireCurrentMetadataSelector(HttpServletRequest request) {
        if (request.getParameterMap().containsKey("scope") || request.getParameterMap().containsKey("resourceScope")) {
            throw new IllegalArgumentException("Use metadataScope for metadata ownership");
        }
    }
}
