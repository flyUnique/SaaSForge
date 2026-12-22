package io.saasforge.notification.application.recipient.bizref;

import io.saasforge.notification.application.recipient.RecipientStrategyResolution;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.BizReferenceRecipientLookupPort;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BizReferenceRecipientLookupCatalogTest {

    @Test
    void indexesLookupPortsByKey() {
        BizReferenceRecipientLookupPort lookup = lookup("customer_profile");

        BizReferenceRecipientLookupCatalog catalog = new BizReferenceRecipientLookupCatalog(List.of(lookup));

        assertThat(catalog.definitions()).extracting(BizReferenceRecipientLookupDefinition::lookupKey)
                .containsExactly("customer_profile");
        assertThat(catalog.find("customer_profile")).containsSame(lookup);
        assertThat(catalog.find("missing")).isEmpty();
    }

    @Test
    void rejectsDuplicateLookupKeys() {
        BizReferenceRecipientLookupPort first = lookup("customer_profile");
        BizReferenceRecipientLookupPort second = lookup("customer_profile");

        assertThatThrownBy(() -> new BizReferenceRecipientLookupCatalog(List.of(first, second)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate lookupKey");
    }

    @Test
    void copiesDefinitionCollections() {
        BizReferenceRecipientLookupDefinition definition = definition("customer_profile");

        assertThat(definition.supportedBizTypes()).containsExactly("CUSTOMER");
        assertThat(definition.fields()).extracting(BizReferenceRecipientFieldDefinition::fieldKey)
                .containsExactly("ownerUserId");
    }

    private static BizReferenceRecipientLookupPort lookup(String lookupKey) {
        return new BizReferenceRecipientLookupPort() {
            @Override
            public BizReferenceRecipientLookupDefinition definition() {
                return BizReferenceRecipientLookupCatalogTest.definition(lookupKey);
            }

            @Override
            public RecipientStrategyResolution resolve(BizReferenceRecipientLookupCommand command) {
                throw new UnsupportedOperationException("test lookup is catalog only");
            }
        };
    }

    private static BizReferenceRecipientLookupDefinition definition(String lookupKey) {
        return new BizReferenceRecipientLookupDefinition(
                lookupKey,
                "客户档案",
                "按客户档案解析内部负责人",
                "customer",
                List.of("CUSTOMER"),
                List.of(new BizReferenceRecipientFieldDefinition(
                        "ownerUserId",
                        "负责人",
                        RecipientType.SYS_USER,
                        List.of(MessageChannel.INBOX),
                        true,
                        "客户档案上的负责人用户"
                ))
        );
    }
}
