package io.saasforge.fileparsing.application.scheduling;

import java.time.Instant;

public record FileParseResourcePermit(Long leaseId, Long poolId, FileParseResourceContext context,
        String token, Instant deadline, Instant leaseUntil) { }
