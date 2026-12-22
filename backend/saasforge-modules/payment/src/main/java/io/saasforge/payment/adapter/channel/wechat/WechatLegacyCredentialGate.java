package io.saasforge.payment.adapter.channel.wechat;

/** The deploying application can retire the original credential source after its verified cutover. */
@FunctionalInterface
public interface WechatLegacyCredentialGate {
    void requireAvailable();

    default DispatchLease acquireDispatch() {
        requireAvailable();
        return () -> { };
    }

    interface DispatchLease extends AutoCloseable {
        @Override
        void close();
    }
}
