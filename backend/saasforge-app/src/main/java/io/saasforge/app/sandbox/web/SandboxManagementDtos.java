package io.saasforge.app.sandbox.web;

import io.saasforge.sandbox.application.SandboxOperationView;
import io.saasforge.sandbox.port.SandboxInlineInputOrigin;
import io.saasforge.sandbox.application.management.SandboxManagementPage;
import io.saasforge.sandbox.application.management.SandboxManagementView;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProcessStatus;

import java.time.Instant;
import java.util.List;

final class SandboxManagementDtos {

    private SandboxManagementDtos() {
    }

    record PageResponse<T>(
            List<T> items,
            String nextCursor
    ) {

        static PageResponse<InstanceResponse> instances(SandboxManagementPage<SandboxManagementView> page) {
            return new PageResponse<>(
                    page.items().stream().map(InstanceResponse::from).toList(),
                    page.nextCursor()
            );
        }

        static PageResponse<OperationResponse> operations(SandboxManagementPage<SandboxOperationView> page) {
            return new PageResponse<>(page.items().stream().map(OperationResponse::from).toList(), page.nextCursor());
        }

        static PageResponse<ProcessResponse> processes(
                SandboxManagementPage<SandboxManagementView.Process> page
        ) {
            return new PageResponse<>(
                    page.items().stream().map(ProcessResponse::from).toList(),
                    page.nextCursor()
            );
        }

        static PageResponse<EventResponse> events(SandboxManagementPage<SandboxManagementView.Event> page) {
            return new PageResponse<>(
                    page.items().stream().map(EventResponse::from).toList(),
                    page.nextCursor()
            );
        }
    }

    record InstanceResponse(
            Long sandboxId,
            String ownerType,
            String ownerRef,
            String templateCode,
            int templateVersion,
            String templateDigest,
            String profileCode,
            int profileVersion,
            String profileDigest,
            String providerCode,
            String protocolVersion,
            String providerRouteDigest,
            SandboxInstanceStatus status,
            long fencingToken,
            long versionNo,
            Instant expiresAt,
            Instant providerSessionExpiresAt,
            Instant createdAt,
            Instant updatedAt
    ) {

        static InstanceResponse from(SandboxManagementView view) {
            return new InstanceResponse(
                    view.sandboxId(),
                    view.ownerType(),
                    view.ownerRef(),
                    view.templateCode(),
                    view.templateVersion(),
                    view.templateDigest(),
                    view.profileCode(),
                    view.profileVersion(),
                    view.profileDigest(),
                    view.providerCode(),
                    view.protocolVersion(),
                    view.providerRouteDigest(),
                    view.status(),
                    view.fencingToken(),
                    view.versionNo(),
                    view.expiresAt(),
                    view.providerSessionExpiresAt(),
                    view.createdAt(),
                    view.updatedAt()
            );
        }
    }

    record ProcessResponse(
            Long processId,
            Long sandboxId,
            Long operationId,
            SandboxProcessStatus status,
            Integer exitCode,
            long versionNo,
            Instant createdAt,
            Instant updatedAt
    ) {

        static ProcessResponse from(SandboxManagementView.Process view) {
            return new ProcessResponse(
                    view.processId(),
                    view.sandboxId(),
                    view.operationId(),
                    view.status(),
                    view.exitCode(),
                    view.versionNo(),
                    view.createdAt(),
                    view.updatedAt()
            );
        }
    }

    record EventResponse(
            Long eventId,
            Long sandboxId,
            Long operationId,
            long sequence,
            String providerEventId,
            SandboxOperationType operationType,
            String eventDigest,
            String payloadJson,
            Instant createdAt
    ) {

        static EventResponse from(SandboxManagementView.Event view) {
            return new EventResponse(
                    view.eventId(),
                    view.sandboxId(),
                    view.operationId(),
                    view.sequence(),
                    view.providerEventId(),
                    view.operationType(),
                    view.eventDigest(),
                    view.payloadJson(),
                    view.createdAt()
            );
        }
    }

    record OperationOriginResponse(String actorType, Long actorId, String executionReference, String reason) {
    }

    record OperationResponse(
            Long operationId,
            Long sandboxId,
            SandboxOperationType operationType,
            SandboxOperationStatus status,
            String idempotencyKey,
            String requestDigest,
            String safeErrorCode,
            String safeErrorMessage,
            String errorCategory,
            Boolean retryableBeforeAccept,
            Instant createdAt,
            Instant updatedAt,
            long versionNo,
            OperationOriginResponse origin
    ) {

        static OperationResponse from(SandboxOperationView view) {
            return new OperationResponse(
                    view.operationId(),
                    view.sandboxId(),
                    view.operationType(),
                    view.status(),
                    view.idempotencyKey(),
                    view.requestDigest(),
                    view.error().map(io.saasforge.sandbox.core.runtime.SandboxError::code).orElse(null),
                    view.error().map(io.saasforge.sandbox.core.runtime.SandboxError::safeMessage).orElse(null),
                    view.error().map(error -> error.category().name()).orElse(null),
                    view.error().map(io.saasforge.sandbox.core.runtime.SandboxError::retryableBeforeAccept).orElse(null),
                    view.createdAt(),
                    view.updatedAt(),
                    view.versionNo(),
                    view.origin().map(origin -> new OperationOriginResponse(origin.actorType(), origin.actorId(),
                            SandboxInlineInputOrigin.isManaged(origin) ? null : origin.executionReference(), origin.reason())).orElse(null)
            );
        }
    }

    record TerminateRequest(
            Long expectedVersionNo,
            String reason,
            String idempotencyKey
    ) {
    }

    record ReconcileRequest(
            Long expectedVersionNo
    ) {
    }
}
