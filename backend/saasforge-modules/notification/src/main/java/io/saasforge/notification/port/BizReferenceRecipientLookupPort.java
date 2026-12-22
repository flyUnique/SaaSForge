package io.saasforge.notification.port;

import io.saasforge.notification.application.recipient.RecipientStrategyResolution;
import io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientLookupCommand;
import io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientLookupDefinition;

public interface BizReferenceRecipientLookupPort {

    BizReferenceRecipientLookupDefinition definition();

    RecipientStrategyResolution resolve(BizReferenceRecipientLookupCommand command);
}
