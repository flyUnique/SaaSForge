package io.saasforge.app.messaging.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.messaging.core.config.MessagingConfigurationQuery;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.security.SecurityContextHolder;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

final class MessagingWebSupport {
    private MessagingWebSupport() { }
    static MetadataOwner owner(Map<String,String> query,String... additional) {
        var allowed=new java.util.HashSet<>(Set.of("scope"));allowed.addAll(java.util.List.of(additional));
        if (!allowed.containsAll(query.keySet())) throw new IllegalArgumentException("MESSAGING_UNKNOWN_QUERY_FIELD");
        return referenceOwner(query.get("scope"));
    }
    static MetadataOwner referenceOwner(String scope) {
        if (scope==null || "APP".equals(scope)) return MetadataOwner.app(SecurityContextHolder.requireContext().appId());
        if ("GLOBAL".equals(scope)) return MetadataOwner.global();
        throw new IllegalArgumentException("MESSAGING_SCOPE_INVALID");
    }
    static MessagingConfigurationQuery query(Map<String,String> query) {
        var page=pageRequest(query);
        return new MessagingConfigurationQuery(query.get("keyword"),query.get("status")==null?null:MessagingConfigurationStatus.valueOf(query.get("status")),page.pageNo(),page.pageSize());
    }
    static PageRequest pageRequest(Map<String,String> query) {
        return PageRequest.of(integer(query.get("pageNo")),integer(query.get("pageSize")));
    }
    private static Integer integer(String value) { return value==null?null:Integer.valueOf(value); }
    static Long id(String id) { return LongValueContract.positiveString(id,"id"); }
    static <T> T required(T value,String field) {
        if (value==null) throw new IllegalArgumentException("MESSAGING_REQUIRED_FIELD:"+field);
        return value;
    }
    static <T,R> PageResult<R> page(MessagingPage<T> source,Function<T,R> project) {
        return PageResult.of(source.items().stream().map(project).toList(),source.total(),new PageRequest(source.pageNo(),source.pageSize()));
    }
}
