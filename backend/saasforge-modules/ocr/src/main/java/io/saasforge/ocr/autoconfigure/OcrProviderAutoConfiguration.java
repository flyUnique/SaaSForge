package io.saasforge.ocr.autoconfigure;

import com.aliyun.teaopenapi.models.Config;
import com.tencentcloudapi.common.Credential;
import com.tencentcloudapi.common.profile.ClientProfile;
import com.tencentcloudapi.common.profile.HttpProfile;
import com.tencentcloudapi.ocr.v20181119.OcrClient;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.file.adapter.http.HttpFileContentDownloader;
import io.saasforge.ocr.adapter.provider.aliyun.AliyunOcrProvider;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.ocr.adapter.provider.customhttp.CustomHttpOcrProvider;
import io.saasforge.ocr.adapter.provider.huawei.HuaweiOcrProvider;
import io.saasforge.ocr.adapter.provider.local.LocalOcrProvider;
import io.saasforge.ocr.adapter.provider.tencent.TencentOcrProvider;
import io.saasforge.ocr.adapter.provider.volcengine.VolcengineOcrProvider;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.port.OcrLegacyDispatchGate;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.ocr.port.OcrProvider;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@AutoConfiguration
@EnableConfigurationProperties(OcrProperties.class)
@ConditionalOnProperty(prefix = "saasforge.ocr", name = "enabled", havingValue = "true")
public class OcrProviderAutoConfiguration {

    private static final List<String> BUILT_IN_CODES = List.of("aliyun", "tencent", "volcengine", "huawei", "local", "custom-http");

    @Bean
    @ConditionalOnMissingBean(io.saasforge.ocr.application.OcrExecutionProfileRegistry.class)
    io.saasforge.ocr.application.OcrExecutionProfileRegistry ocrExecutionProfileRegistry(OcrProperties properties) {
        return new io.saasforge.ocr.application.OcrExecutionProfileRegistry(properties.getProfiles().stream()
                .map(profile -> new io.saasforge.ocr.application.OcrExecutionProfileRegistry.RegisteredProfile(
                        profile.getSourceAppId(), profile.getCode(), profile.getVersion(), profile.getProviderCode(),
                        profile.getOptions(), profile.isActive())).toList());
    }

    @Bean
    SmartInitializingSingleton ocrConfigurationValidation(OcrProperties properties,
            ObjectProvider<OcrProviderRegistry> registries, ObjectProvider<ProviderHttpCredentials> credentials, Environment environment) {
        return () -> {
            if (environment.containsProperty("saasforge.ocr.custom-http.authorization")
                    || environment.containsProperty("OCR_CUSTOM_HTTP_AUTHORIZATION")) {
                throw new IllegalArgumentException("Legacy custom OCR authorization must be imported before startup");
            }
            properties.validateCommon();
            var registry = registries.getIfAvailable();
            if (registry == null) {
                throw new IllegalArgumentException("Enabled OCR requires a configured or explicitly supplied provider registry");
            }
            if (properties.getAliyun() != null && properties.getAliyun().isManagedEnabled()) {
                requireManagedNativeProvider(properties, registry, "aliyun");
            }
            if (properties.getTencent() != null && properties.getTencent().isManagedEnabled()) {
                requireManagedNativeProvider(properties, registry, "tencent");
            }
            if (properties.getVolcengine() != null && properties.getVolcengine().isManagedEnabled()) {
                requireManagedNativeProvider(properties, registry, "volcengine");
            }
            if (properties.getHuawei() != null && properties.getHuawei().isManagedEnabled()) {
                requireManagedNativeProvider(properties, registry, "huawei");
            }
            if (configuredProviders(properties).contains("custom-http")) {
                properties.validateProvider("custom-http");
                var provider = registry.require("custom-http");
                if (!(provider instanceof CustomHttpOcrProvider)) {
                    throw new IllegalArgumentException("Configured custom HTTP OCR cannot be shadowed by an external provider");
                }
                if (properties.getCustomHttp().getAuthMode() == OcrProperties.CustomHttp.AuthMode.ANONYMOUS) {
                    var authorizer = credentials.getIfAvailable();
                    if (authorizer != null) authorizer.requireAnonymousOcrDeployment();
                } else if (!provider.requiresHttpCredentialProof()) {
                    throw new IllegalArgumentException("Configured custom HTTP OCR requires managed authentication");
                }
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean(OcrProviderRegistry.class)
    OcrProviderRegistry ocrProviderRegistry(OcrProperties properties, ObjectProvider<OcrProvider> externalProviders,
            ObjectProvider<ObjectMapper> mappers, ObjectProvider<Clock> clocks, ObjectProvider<ProviderHttpCredentials> credentials,
            ObjectProvider<OcrNativeCredentials> nativeCredentials, ObjectProvider<OcrLegacyDispatchGate> legacyDispatch,
            @Qualifier("nativeOcrSdkHttpClient") ObjectProvider<OkHttpClient> transports) throws Exception {
        properties.validateCommon();
        var providers = new LinkedHashMap<String, OcrProvider>();
        externalProviders.orderedStream().forEach(provider -> {
            String code = OcrProviderRegistry.canonicalCode(provider.providerCode());
            if (providers.putIfAbsent(code, provider) != null) {
                throw new IllegalArgumentException("Duplicate OCR provider code: " + code);
            }
        });
        int externalCount = providers.size();
        Set<String> configured = configuredProviders(properties);
        String defaultCode = blank(properties.getProvider()) ? null
                : OcrProviderRegistry.canonicalCode(properties.getProvider());
        // A single pre-existing SPI override may still supply the deployment default without native credentials.
        if (externalCount == 1 && configured.isEmpty() && !providers.containsKey(defaultCode)) {
            defaultCode = providers.keySet().iterator().next();
        }
        Set<String> required = new LinkedHashSet<>(configured);
        if (externalCount == 0 && defaultCode != null && BUILT_IN_CODES.contains(defaultCode)) {
            required.add(defaultCode);
        }
        for (String code : required) {
            if (!providers.containsKey(code)) {
                properties.validateProvider(code);
                providers.put(code, createProvider(code, properties, mappers, clocks, credentials, nativeCredentials, transports,
                        legacyDispatch.getIfAvailable(OcrLegacyDispatchGate::unrestricted)));
            }
        }
        if (providers.isEmpty()) {
            throw new IllegalArgumentException("Enabled OCR requires a configured or explicitly supplied provider");
        }
        return new OcrProviderRegistry(providers.values(), defaultCode);
    }

    private static void requireManagedNativeProvider(OcrProperties properties, OcrProviderRegistry registry, String code) {
        properties.validateProvider(code);
        if (!registry.require(code).requiresManagedCredentialProof()) {
            throw new IllegalArgumentException("Configured native OCR provider requires managed authentication");
        }
    }

    private static Set<String> configuredProviders(OcrProperties p) {
        Set<String> configured = new LinkedHashSet<>();
        if (p.getAliyun() != null && (p.getAliyun().isManagedEnabled() || !blank(p.getAliyun().getAccessKeyId()) || !blank(p.getAliyun().getAccessKeySecret()))) {
            configured.add("aliyun");
        }
        if (p.getTencent() != null && (p.getTencent().isManagedEnabled() || !blank(p.getTencent().getSecretId()) || !blank(p.getTencent().getSecretKey()))) {
            configured.add("tencent");
        }
        if (p.getVolcengine() != null && (p.getVolcengine().isManagedEnabled() || !blank(p.getVolcengine().getAccessKeyId())
                || !blank(p.getVolcengine().getSecretAccessKey()) || !blank(p.getVolcengine().getSessionToken()))) {
            configured.add("volcengine");
        }
        if (p.getHuawei() != null && (p.getHuawei().isManagedEnabled() || !blank(p.getHuawei().getAccessKeyId()) || !blank(p.getHuawei().getSecretAccessKey())
                || !blank(p.getHuawei().getProjectId()) || !blank(p.getHuawei().getSessionToken()))) configured.add("huawei");
        if (p.getLocal() != null && (!blank(p.getLocal().getEndpoint()) || !blank(p.getLocal().getAuthorization())
                || !p.getLocal().getSourceAllowedHosts().isEmpty())) configured.add("local");
        if (p.getCustomHttp() != null && (!blank(p.getCustomHttp().getBaseUrl()) || p.getCustomHttp().getProviderId() != null
                || p.getCustomHttp().getAuthMode() != null)) {
            configured.add("custom-http");
        }
        return configured;
    }

    private static OcrProvider createProvider(String code, OcrProperties p, ObjectProvider<ObjectMapper> mappers,
            ObjectProvider<Clock> clocks, ObjectProvider<ProviderHttpCredentials> credentials,
            ObjectProvider<OcrNativeCredentials> nativeCredentials, ObjectProvider<OkHttpClient> transports,
            OcrLegacyDispatchGate legacyDispatch) throws Exception {
        return switch (code) {
            case "aliyun" -> {
                if (p.getAliyun().isManagedEnabled()) {
                    var target = p.getAliyun().managedTarget();
                    var managed = requireNativeCredentials(nativeCredentials);
                    managed.requireTarget(target);
                    yield new AliyunOcrProvider(target, p.getRequestTimeout(), clocks.getObject(), managed,
                            transports.getIfAvailable(OkHttpClient::new));
                }
                var managed = nativeCredentials.getIfAvailable();
                if (managed != null) managed.requireLegacyTargetAllowed(
                        io.saasforge.credential.core.model.CredentialMaterial.CloudVendor.ALIYUN);
                Config config = new Config().setAccessKeyId(p.getAliyun().getAccessKeyId())
                        .setAccessKeySecret(p.getAliyun().getAccessKeySecret())
                        .setConnectTimeout(p.requestTimeoutMillis()).setReadTimeout(p.requestTimeoutMillis());
                config.endpoint = p.getAliyun().getEndpoint();
                yield new AliyunOcrProvider(new com.aliyun.ocr_api20210707.Client(config), legacyDispatch);
            }
            case "tencent" -> {
                if (p.getTencent().isManagedEnabled()) {
                    var target = p.getTencent().managedTarget();
                    var managed = requireNativeCredentials(nativeCredentials);
                    managed.requireTarget(target);
                    yield new TencentOcrProvider(target, p.getRequestTimeout(), clocks.getObject(), managed,
                            transports.getIfAvailable(OkHttpClient::new));
                }
                var managed = nativeCredentials.getIfAvailable();
                if (managed != null) managed.requireLegacyTargetAllowed(
                        io.saasforge.credential.core.model.CredentialMaterial.CloudVendor.TENCENT);
                HttpProfile http = new HttpProfile();
                http.setConnTimeout(p.requestTimeoutSeconds());
                http.setReadTimeout(p.requestTimeoutSeconds());
                http.setWriteTimeout(p.requestTimeoutSeconds());
                ClientProfile profile = new ClientProfile();
                profile.setHttpProfile(http);
                yield new TencentOcrProvider(new OcrClient(new Credential(p.getTencent().getSecretId(), p.getTencent().getSecretKey()),
                        p.getTencent().getRegion(), profile), legacyDispatch);
            }
            case "volcengine" -> {
                var v = p.getVolcengine();
                if (v.isManagedEnabled()) {
                    var nativeVault = requireNativeCredentials(nativeCredentials);
                    var target = v.managedTarget();
                    nativeVault.requireTarget(target);
                    yield new VolcengineOcrProvider(transports.getIfAvailable(OkHttpClient::new), mappers.getObject(),
                            target, p.getRequestTimeout(), clocks.getObject(), nativeVault);
                }
                requireLegacyAllowed(nativeCredentials, CloudVendor.VOLCENGINE);
                yield new VolcengineOcrProvider(HttpClient.newBuilder().connectTimeout(p.getRequestTimeout())
                        .followRedirects(HttpClient.Redirect.NEVER).build(), mappers.getObject(), URI.create(v.getEndpoint()),
                        v.getRegion(), v.getAccessKeyId(), v.getSecretAccessKey(), v.getSessionToken(),
                        p.getRequestTimeout(), clocks.getObject(), legacyDispatch);
            }
            case "huawei" -> {
                var v = p.getHuawei();
                if (v.isManagedEnabled()) {
                    var nativeVault = requireNativeCredentials(nativeCredentials);
                    var target = v.managedTarget();
                    var binding = nativeVault.bindingIdentity(target);
                    if (binding == null) throw new IllegalArgumentException("Managed Huawei OCR registration is unavailable");
                    yield new HuaweiOcrProvider(transports.getIfAvailable(OkHttpClient::new), mappers.getObject(),
                            target, v.getTextOperation(), v.isSingleOrientationMode(), v.isEraseSeal(),
                            p.getRequestTimeout(), clocks.getObject(), nativeVault, binding);
                }
                requireLegacyAllowed(nativeCredentials, CloudVendor.HUAWEI);
                yield new HuaweiOcrProvider(nativeClient(p), mappers.getObject(), URI.create(v.getEndpoint()), v.getProjectId(),
                        v.getAccessKeyId(), v.getSecretAccessKey(), v.getSessionToken(), v.getTextOperation(),
                        v.isSingleOrientationMode(), v.isEraseSeal(), p.getRequestTimeout(), clocks.getObject(), legacyDispatch);
            }
            case "local" -> {
                var v = p.getLocal();
                yield new LocalOcrProvider(nativeClient(p), mappers.getObject(), URI.create(v.getEndpoint()), v.getAuthorization(),
                        v.getProtocol(), p.getRequestTimeout(), new HttpFileContentDownloader(v.downloadPolicy()));
            }
            case "custom-http" -> {
                var config = p.getCustomHttp();
                URI endpoint = URI.create(config.getBaseUrl());
                var authorizer = credentials.getIfAvailable();
                if (config.getAuthMode() == OcrProperties.CustomHttp.AuthMode.ANONYMOUS) {
                    yield new CustomHttpOcrProvider(nativeClient(p), mappers.getObject(), endpoint, p.getRequestTimeout());
                }
                if (authorizer == null) throw new IllegalArgumentException("Custom HTTP OCR credentials are unavailable");
                var route = config.managedSelection().resolve(authorizer);
                yield new CustomHttpOcrProvider(authorizer.httpClient(), mappers.getObject(), route, authorizer, p.getRequestTimeout());
            }
            default -> throw new IllegalArgumentException("Unsupported built-in OCR provider");
        };
    }

    private static void requireLegacyAllowed(ObjectProvider<OcrNativeCredentials> nativeCredentials, CloudVendor vendor) {
        var managed = nativeCredentials.getIfAvailable();
        if (managed != null) managed.requireLegacyTargetAllowed(vendor);
    }

    private static OcrNativeCredentials requireNativeCredentials(ObjectProvider<OcrNativeCredentials> credentials) {
        var registered = credentials.getIfAvailable();
        if (registered == null) throw new IllegalArgumentException("Managed native OCR credentials are unavailable");
        return registered;
    }

    private static HttpClient nativeClient(OcrProperties properties) {
        return HttpClient.newBuilder().connectTimeout(properties.getRequestTimeout()).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
