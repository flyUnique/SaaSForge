package io.saasforge.notification.application;

import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Explicit, versioned selection of at most one page. Empty input never means all deliveries. */
public record DispatchSelectedDeliveriesCommand(SecurityContext context, List<Selection> selections) {

    public DispatchSelectedDeliveriesCommand {
        Objects.requireNonNull(context, "context must not be null");
        if (selections == null || selections.isEmpty() || selections.size() > 100) {
            throw invalidSelection();
        }
        var ids = new HashSet<Long>();
        for (var selection : selections) {
            if (selection == null || selection.deliveryId() == null || selection.deliveryId() <= 0
                    || selection.versionNo() == null || selection.versionNo() < 0 || !ids.add(selection.deliveryId())) {
                throw invalidSelection();
            }
        }
        selections = List.copyOf(selections);
    }

    private static NotificationException invalidSelection() {
        return new NotificationException(ErrorType.BAD_REQUEST, "NOTIFICATION_SELECTION_INVALID",
                "Select 1 to 100 distinct delivery IDs with their current revisions");
    }

    public record Selection(Long deliveryId, Long versionNo) {
    }
}
