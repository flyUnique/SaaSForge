package io.saasforge.fileparsing.application.scheduling;

import io.saasforge.fileparsing.config.FileParsingProperties;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Shared metadata-only resolution for native dispatch and frozen Tool targets; no permits or effects are created. */
public final class FileParseResourcePolicies {
    private FileParseResourcePolicies() { }
    public static FileParseResourcePolicy resolve(Long appId,String kind,String provider,String profile,List<FileParseResourceRegistration> registrations,FileParsingProperties properties) {
        if(appId==null || appId<1)throw new IllegalArgumentException("FILE_PARSE_RESOURCE_APP_REQUIRED");
        Objects.requireNonNull(properties);Objects.requireNonNull(registrations);
        var matches=registrations.stream().filter(registration->registration.matches(appId,kind,provider,profile)).toList();
        if(matches.size()>1)throw new IllegalStateException("FILE_PARSE_RESOURCE_ROUTE_AMBIGUOUS");
        var policy=matches.isEmpty()?new FileParseResourcePolicy(false,Set.of(),kind+":"+provider+":"+profile+":"+provider,
                properties.getResourceConcurrency(),properties.getResourceTenantConcurrency(),properties.getResourceAdmissionsPerMinute(),
                Duration.ofMinutes(1),Duration.ofSeconds(30),properties.getResourcePolicyGeneration()):matches.getFirst().policy();
        policy.authorize(appId);return policy;
    }
}
