package io.saasforge.payment.adapter.channel.wechat;

import io.saasforge.payment.config.PaymentProperties;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

class WechatPayCredentialLoader {

    private static final String CLASSPATH_PREFIX = "classpath:";
    private static final String FILE_PREFIX = "file:";

    private final ResourceLoader resourceLoader;

    WechatPayCredentialLoader(ResourceLoader resourceLoader) {
        this.resourceLoader = Objects.requireNonNull(resourceLoader, "resourceLoader must not be null");
    }

    ResolvedWechatPayCredentials load(PaymentProperties.Wechat properties) {
        Objects.requireNonNull(properties, "properties must not be null");
        return new ResolvedWechatPayCredentials(
                readPem(
                        properties.getMerchantPrivateKeyPath(),
                        "payment wechat merchantPrivateKeyPath"
                ),
                readPem(
                        properties.getWechatPublicKeyPath(),
                        "payment wechat wechatPublicKeyPath"
                )
        );
    }

    private String readPem(String location, String propertyName) {
        Resource resource = resolve(location);
        if (!resource.exists() || !resource.isReadable()) {
            throw unreadableResource(propertyName);
        }
        try {
            return resource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw unreadableResource(propertyName);
        }
    }

    private Resource resolve(String location) {
        if (location.startsWith(CLASSPATH_PREFIX) || location.startsWith(FILE_PREFIX)) {
            return resourceLoader.getResource(location);
        }
        return new FileSystemResource(location);
    }

    private static IllegalArgumentException unreadableResource(String propertyName) {
        return new IllegalArgumentException(propertyName + " must reference a readable PEM resource");
    }
}
