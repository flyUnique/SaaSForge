package io.saasforge.app.notification.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.notification.application.ListInboxPageQuery;
import io.saasforge.notification.application.InboxMessageView;
import io.saasforge.notification.application.InboxMessageViewFactory;
import io.saasforge.notification.application.MarkAllInboxReadCommand;
import io.saasforge.notification.application.MarkInboxReadCommand;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.InboxMessagePage;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.PrincipalType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications")
@RequirePrincipal(PrincipalType.CUSTOMER)
public class NotificationInboxController {

    private final NotificationApplicationService notificationApplicationService;
    private final InboxMessageViewFactory inboxMessageViewFactory;

    public NotificationInboxController(
            NotificationApplicationService notificationApplicationService,
            InboxMessageViewFactory inboxMessageViewFactory
    ) {
        this.notificationApplicationService = notificationApplicationService;
        this.inboxMessageViewFactory = inboxMessageViewFactory;
    }

    @GetMapping("/inbox")
    public WebResponse<PageResult<InboxMessageView>> listInbox(
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        InboxMessagePage page = notificationApplicationService.listInboxPage(new ListInboxPageQuery(
                context,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        return WebResponse.success(PageResult.of(
                page.items().stream().map(inboxMessageViewFactory::create).toList(),
                page.total(),
                pageRequest
        ));
    }

    @GetMapping("/inbox/unread-count")
    public WebResponse<UnreadCountResponse> countUnreadInbox() {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(new UnreadCountResponse(notificationApplicationService.countUnreadInbox(context)));
    }

    @PostMapping("/inbox/{inboxId}/read")
    public WebResponse<InboxMessageView> markInboxRead(@PathVariable Long inboxId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(inboxMessageViewFactory.create(
                notificationApplicationService.markInboxRead(new MarkInboxReadCommand(context, inboxId))
        ));
    }

    @PostMapping("/inbox/read-all")
    public WebResponse<ReadAllInboxResponse> markAllInboxRead() {
        SecurityContext context = SecurityContextHolder.requireContext();
        int updated = notificationApplicationService.markAllInboxRead(new MarkAllInboxReadCommand(context)).size();
        return WebResponse.success(new ReadAllInboxResponse((long) updated));
    }

    public record UnreadCountResponse(Long unreadCount) {
    }

    public record ReadAllInboxResponse(Long updatedCount) {
    }
}
