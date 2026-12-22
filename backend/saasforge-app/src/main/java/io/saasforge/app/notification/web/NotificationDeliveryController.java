package io.saasforge.app.notification.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.notification.application.BatchDispatchMessageDeliveriesCommand;
import io.saasforge.notification.application.BatchDispatchMessageDeliveriesResult;
import io.saasforge.notification.application.DispatchMessageDeliveryCommand;
import io.saasforge.notification.application.DispatchSelectedDeliveriesCommand;
import io.saasforge.notification.application.SelectedDeliveryDispatchResult;
import io.saasforge.notification.application.ListMessageDeliveriesQuery;
import io.saasforge.notification.application.MessageDeliveryListItem;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.RecordMessageReceiptCommand;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/v1/notifications")
@RequirePrincipal(PrincipalType.SYS_USER)
public class NotificationDeliveryController {

    private static final String RESOURCE_CODE = "notification:message";
    private static final String READ_PERMISSION_CODE = "notification:message:read";
    private static final String MANAGE_PERMISSION_CODE = "notification:message:manage";

    private final NotificationApplicationService notificationApplicationService;

    public NotificationDeliveryController(NotificationApplicationService notificationApplicationService) {
        this.notificationApplicationService = notificationApplicationService;
    }

    @GetMapping("/deliveries")
    @RequirePermission(
            permissionCode = READ_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<MessageDeliveryListItem>> listDeliveries(
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) MessageChannel channel,
            @RequestParam(required = false) MessageType messageType,
            @RequestParam(required = false) MessageDeliveryStatus status,
            @RequestParam(required = false) Long requestId
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        var page = notificationApplicationService.listDeliveries(new ListMessageDeliveriesQuery(
                context,
                keyword,
                channel,
                messageType,
                status,
                requestId,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        return WebResponse.success(PageResult.of(page.items(), page.total(), pageRequest));
    }

    @GetMapping("/deliveries/{deliveryId}")
    @RequirePermission(
            permissionCode = READ_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<MessageDeliveryListItem> getDelivery(@PathVariable Long deliveryId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(notificationApplicationService.getDeliveryView(context, deliveryId));
    }

    @PostMapping("/deliveries/{deliveryId}/dispatch")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<MessageDeliveryListItem> dispatchDelivery(@PathVariable Long deliveryId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(notificationApplicationService.dispatchDeliveryView(
                new DispatchMessageDeliveryCommand(context, deliveryId)
        ));
    }

    @PostMapping("/deliveries/dispatch-selected")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<SelectedDeliveryDispatchResult> dispatchSelected(
            @RequestBody DispatchSelectedRequest request
    ) {
        return WebResponse.success(notificationApplicationService.dispatchSelectedDeliveries(
                new DispatchSelectedDeliveriesCommand(SecurityContextHolder.requireContext(), request.selections())));
    }

    public record DispatchSelectedRequest(List<DispatchSelectedDeliveriesCommand.Selection> selections) {
    }

    @PostMapping("/deliveries/batch-dispatch")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<BatchDispatchMessageDeliveriesResult> batchDispatchDeliveries(
            @RequestBody BatchDispatchDeliveriesRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(notificationApplicationService.batchDispatchDeliveries(
                new BatchDispatchMessageDeliveriesCommand(
                        context,
                        request.status(),
                        request.channel(),
                        request.templateCode(),
                        request.createdFrom(),
                        request.createdTo(),
                        request.limit()
                )
        ));
    }

    @PostMapping("/receipts")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DeliveryReceiptResponse> recordReceipt(@RequestBody RecordReceiptRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        MessageDelivery delivery = notificationApplicationService.recordReceipt(new RecordMessageReceiptCommand(
                context,
                request.providerCode(),
                request.providerMessageId(),
                request.providerStatus(),
                request.delivered(),
                request.errorCode(),
                request.errorMessage()
        ));
        return WebResponse.success(new DeliveryReceiptResponse(
                delivery.id(), delivery.requestId(), delivery.status(), delivery.versionNo()));
    }

    public record DeliveryReceiptResponse(Long id, Long requestId, MessageDeliveryStatus status, Long versionNo) {
    }

    public record RecordReceiptRequest(
            String providerCode,
            String providerMessageId,
            String providerStatus,
            boolean delivered,
            String errorCode,
            String errorMessage
    ) {
    }

    public record BatchDispatchDeliveriesRequest(
            MessageDeliveryStatus status,
            MessageChannel channel,
            String templateCode,
            Instant createdFrom,
            Instant createdTo,
            int limit
    ) {
    }
}
