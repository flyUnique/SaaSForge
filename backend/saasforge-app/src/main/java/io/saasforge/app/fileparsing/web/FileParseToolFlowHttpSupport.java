package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPage;

/** HTTP scalar parsing and the existing app page wrapper; no business or scope decisions live here. */
final class FileParseToolFlowHttpSupport {
    private FileParseToolFlowHttpSupport() {
    }

    static Long id(String value) {
        return InternalIdStrings.requirePositive(value);
    }

    static Long optionalId(String value) {
        return value == null ? null : id(value);
    }

    static <T> WebResponse<PageResult<T>> page(FlowPage<T> value) {
        return WebResponse.success(PageResult.of(value.items(), value.total(), new PageRequest(value.pageNo(), value.pageSize())));
    }
}
