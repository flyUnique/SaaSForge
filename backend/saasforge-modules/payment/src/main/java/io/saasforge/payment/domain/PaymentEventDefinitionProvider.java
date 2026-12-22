package io.saasforge.payment.domain;

import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;

import java.util.Collection;
import java.util.List;
import java.util.Map;

public final class PaymentEventDefinitionProvider implements EventDefinitionProvider {

    private static final String SOURCE_MODULE = "payment";
    private static final String PROVIDER_ID = "payment-events";
    private static final EventDefinition PAYMENT_SUCCEEDED_DEFINITION = new EventDefinition(
            PaymentSucceeded.EVENT_TYPE,
            "支付成功",
            "支付单已成功支付",
            SOURCE_MODULE,
            "payment",
            1,
            true,
            Map.of(
                    "paymentId", field("paymentId", EventFieldType.LONG_ID, false, false, "支付 ID"),
                    "paymentNo", field("paymentNo", EventFieldType.STRING, true, true, "支付单号"),
                    "bizType", field("bizType", EventFieldType.STRING, true, true, "关联业务类型"),
                    "bizId", field("bizId", EventFieldType.STRING, true, false, "关联业务标识"),
                    "amount", field("amount", EventFieldType.DECIMAL, true, true, "支付金额"),
                    "currency", field("currency", EventFieldType.STRING, true, true, "支付币种")
            ),
            List.of("IAM_AUDIENCE"),
            Map.of(
                    "paymentNo", "PAY202607310001",
                    "bizType", "order",
                    "bizId", "1001",
                    "amount", "6000.00",
                    "currency", "HKD"
            )
    );

    @Override
    public String sourceModule() {
        return SOURCE_MODULE;
    }

    @Override
    public String providerId() {
        return PROVIDER_ID;
    }

    @Override
    public Collection<EventDefinition> definitions() {
        return List.of(PAYMENT_SUCCEEDED_DEFINITION);
    }

    private static EventFieldDefinition field(
            String fieldName,
            EventFieldType fieldType,
            boolean conditionAllowed,
            boolean templateAllowed,
            String description
    ) {
        return new EventFieldDefinition(
                fieldName,
                fieldType,
                true,
                conditionAllowed,
                templateAllowed,
                false,
                description
        );
    }
}
