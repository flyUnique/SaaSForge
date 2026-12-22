package io.saasforge.app.bi.share;

import io.saasforge.bi.application.port.BiQueryShareAuthority;
import io.saasforge.bi.application.port.BiShareQueryAuthorityPort;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;

import java.util.Set;

public final class ExchangeBiShareQueryAuthorityAdapter implements BiShareQueryAuthorityPort {
    private final PublishedExchangeQueryReadService queries;

    public ExchangeBiShareQueryAuthorityAdapter(PublishedExchangeQueryReadService queries) {
        this.queries = queries;
    }

    @Override
    public BiQueryShareAuthority capture(SecurityContext issuer, Long queryVersionId) {
        try {
            var authority = queries.captureSharedAuthority(issuer, queryVersionId);
            var scopes = authority.scopes();
            return new BiQueryShareAuthority(authority.queryVersionId(), authority.queryDigest(),
                    authority.securityContractDigest(), scopes.fingerprint(), scopes.grants().stream()
                            .map(grant -> new SecurityDataScope(scopes.resourceCode(), grant.scopeType(), grant.bindingId())).toList(),
                    authority.requiredPermissionCode() == null ? Set.of() : Set.of(authority.requiredPermissionCode()),
                    Set.copyOf(scopes.orgIds()), Set.copyOf(scopes.positionIds()));
        } catch (IllegalArgumentException failure) {
            if ("EXCHANGE_SHARE_SCOPE_UNSUPPORTED".equals(failure.getMessage())) {
                throw new ApplicationException(ErrorType.BUSINESS, "BI_SHARE_SCOPE_UNSUPPORTED",
                        "此查询使用个人身份、数据库会话或自定义数据范围，暂不能公开分享；请使用可委托的全部或部门范围查询。");
            }
            throw unavailable();
        } catch (RuntimeException failure) {
            throw unavailable();
        }
    }

    private static ApplicationException unavailable() {
        return new ApplicationException(ErrorType.BUSINESS, "BI_SHARE_AUTHORITY_UNAVAILABLE",
                "当前查询、数据源授权或数据范围不可用，无法创建分享。");
    }
}
