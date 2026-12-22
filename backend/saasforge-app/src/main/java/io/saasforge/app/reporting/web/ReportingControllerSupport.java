package io.saasforge.app.reporting.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.function.Function;

abstract class ReportingControllerSupport {

    final SecurityContext context() {
        return SecurityContextHolder.requireContext();
    }

    final <T> T required(ObjectProvider<T> provider) {
        T service = provider.getIfAvailable();
        if (service == null) {
            throw unavailable();
        }
        return service;
    }

    final PageRequest page(Integer pageNo, Integer pageSize) {
        try {
            return PageRequest.of(pageNo, pageSize);
        } catch (IllegalArgumentException exception) {
            throw ReportingStrictRequest.invalidRequest(exception);
        }
    }

    final int offset(PageRequest request) {
        long offset = request.offset();
        if (offset > Integer.MAX_VALUE) {
            throw ReportingStrictRequest.invalidRequest();
        }
        return (int) offset;
    }

    final <S, T> PageResult<T> pageResult(
            List<S> items,
            long total,
            PageRequest request,
            Function<S, T> mapper
    ) {
        return PageResult.of(items.stream().map(mapper).toList(), total, request);
    }

    private static ReportingRuntimeException unavailable() {
        return new ReportingRuntimeException(
                ReportingErrorCode.SERVICE_UNAVAILABLE,
                ReportingErrorCode.SERVICE_UNAVAILABLE.externalCode()
        );
    }
}
