package io.saasforge.app.credential.payment;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.payment.adapter.channel.wechat.WechatLegacyCredentialGate;

import javax.sql.DataSource;

public final class WechatLegacyGateFixture {
    private WechatLegacyGateFixture() { }

    public static WechatLegacyCredentialGate gate(DataSource dataSource) {
        return new WechatLegacyCredentialConfiguration()
                .wechatLegacyCredentialGate(new CredentialAdoptionReadiness(dataSource), dataSource);
    }
}
