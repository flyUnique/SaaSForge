package io.saasforge.fileparsing.adapter.preprocess;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/** Shared closed archive type policy; each owning boundary can only reduce its accepted ceiling. */
public final class FileParseArchivePolicies {
    private FileParseArchivePolicies() { }
    public static Set<String> allowedTypes(Object configured,Set<String> ceiling) {
        var allowed=ceiling.stream().map(FileParseArchivePolicies::canonicalContentType).collect(java.util.stream.Collectors.toSet());
        if(configured==null) {
            if(allowed.isEmpty())throw new IllegalArgumentException("archive content type policy must not be empty");
            return Set.copyOf(allowed);
        }
        if(!(configured instanceof Iterable<?> iterable))throw new IllegalArgumentException("archive content types must be a collection");
        var requested=new LinkedHashSet<String>();
        for(Object item:iterable) {
            if(item==null)throw new IllegalArgumentException("archive content types must not contain null");
            var type=canonicalContentType(item.toString());if(allowed.contains(type))requested.add(type);
        }
        if(requested.isEmpty())throw new IllegalArgumentException("archive content types are outside the accepted policy");
        return Set.copyOf(requested);
    }
    public static String canonicalContentType(String value) {
        if(value==null || value.isBlank())throw new IllegalArgumentException("contentType must not be blank");
        var canonical=value.split(";",2)[0].trim().toLowerCase(Locale.ROOT);
        if(canonical.isBlank())throw new IllegalArgumentException("contentType must not be blank");return canonical;
    }
}
