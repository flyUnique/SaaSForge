package io.saasforge.notification.port;

import io.saasforge.notification.application.templateroute.ResolveMessageTemplateRouteCommand;
import io.saasforge.notification.application.templateroute.region.TemplateRouteRegion;

import java.util.Optional;

public interface ContactRegionResolverPort {

    Optional<TemplateRouteRegion> resolveRegion(ResolveMessageTemplateRouteCommand command);
}
