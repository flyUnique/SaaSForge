package io.saasforge.reporting.application.share;

import io.saasforge.reporting.domain.definition.ReportViewType;

import java.time.Instant;

public record CreateReportSnapshotShareCommand(Long snapshotId, Instant expiresAt, ReportViewType allowedViewType) { }
