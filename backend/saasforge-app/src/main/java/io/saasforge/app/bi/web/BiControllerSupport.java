package io.saasforge.app.bi.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.bi.application.common.BiAccessPolicy;
import io.saasforge.bi.application.common.BiException;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;

abstract class BiControllerSupport {

    private final BiAccessPolicy accessPolicy = new BiAccessPolicy();

    final SecurityContext requireControlPlane(String permissionCode) {
        SecurityContext context = SecurityContextHolder.requireContext();
        accessPolicy.requireControlPlane(context, permissionCode);
        return context;
    }

    final <T> T required(ObjectProvider<T> provider) {
        T bean = provider.getIfAvailable();
        if (bean == null) {
            throw BiException.unavailable();
        }
        return bean;
    }

    final PageRequest page(Integer pageNo, Integer pageSize) {
        return PageRequest.of(pageNo, pageSize);
    }

    final BiVersionStatus status(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return BiVersionStatus.valueOf(value);
        } catch (IllegalArgumentException exception) {
            throw new BiRuntimeException(
                    "BI_INVALID_REQUEST", "Invalid BI version status");
        }
    }

    final int offset(PageRequest request) {
        long offset = request.offset();
        if (offset > Integer.MAX_VALUE) {
            throw new BiRuntimeException("BI_INVALID_REQUEST", "BI page offset is too large");
        }
        return (int) offset;
    }
}
