package io.saasforge.payment.adapter.channel.wechat;

record ResolvedWechatPayCredentials(
        String merchantPrivateKeyPem,
        String wechatPublicKeyPem
) {
}
