package io.saasforge.app.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import org.slf4j.Marker;

import java.util.Set;

/** SDK signing diagnostics can expose request bodies, signatures and temporary credentials. */
public final class ProviderSdkSigningLogFilter extends TurboFilter {
    private static final Set<String> SIGNING_LOGGERS = Set.of(
            "com.aliyun.sdk.gateway.pop.interceptor.httpRequest.HttpReqInterceptor",
            "com.wechat.pay.java.core.auth.WechatPay2Credential",
            "com.wechat.pay.java.core.auth.WechatPay2Validator",
            "com.wechat.pay.java.core.cipher.AbstractVerifier",
            "com.wechat.pay.java.service.payments.jsapi.JsapiServiceExtension"
    );

    @Override
    public FilterReply decide(Marker marker, Logger logger, Level level, String format, Object[] parameters, Throwable error) {
        return SIGNING_LOGGERS.contains(logger.getName()) ? FilterReply.DENY : FilterReply.NEUTRAL;
    }
}
