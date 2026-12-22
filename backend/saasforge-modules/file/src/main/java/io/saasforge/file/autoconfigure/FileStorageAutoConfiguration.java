package io.saasforge.file.autoconfigure;

import io.saasforge.file.adapter.storage.minio.MinioObjectStoragePort;
import io.saasforge.file.adapter.storage.tencent.TencentCosObjectStoragePort;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.port.ObjectStoragePort;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.ClientConfig;
import com.qcloud.cos.auth.BasicCOSCredentials;
import com.qcloud.cos.auth.COSCredentials;
import com.qcloud.cos.region.Region;
import io.minio.MinioClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@EnableConfigurationProperties(FileProperties.class)
public class FileStorageAutoConfiguration {

    @Bean
    @ConditionalOnClass(MinioClient.class)
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "saasforge.file.storage", name = "provider", havingValue = "minio", matchIfMissing = true)
    public MinioClient fileMinioClient(FileProperties properties) {
        FileProperties.Storage storage = properties.getStorage();
        return MinioClient.builder()
                .endpoint(storage.getEndpoint())
                .credentials(storage.getAccessKey(), storage.getSecretKey())
                .build();
    }

    @Bean
    @ConditionalOnMissingBean(ObjectStoragePort.class)
    @ConditionalOnProperty(prefix = "saasforge.file.storage", name = "provider", havingValue = "minio", matchIfMissing = true)
    public ObjectStoragePort minioObjectStoragePort(MinioClient fileMinioClient, FileProperties properties) {
        return new MinioObjectStoragePort(fileMinioClient, properties);
    }

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnClass(COSClient.class)
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "saasforge.file.storage", name = "provider", havingValue = "tencent-cos")
    public COSClient fileTencentCosClient(FileProperties properties) {
        FileProperties.Storage storage = properties.getStorage();
        COSCredentials credentials = new BasicCOSCredentials(storage.getAccessKey(), storage.getSecretKey());
        ClientConfig clientConfig = new ClientConfig(new Region(storage.getRegion()));
        clientConfig.setPrintShutdownStackTrace(false);
        clientConfig.setRedirectsEnabled(false);
        clientConfig.setConnectionTimeout(2000);
        clientConfig.setConnectionRequestTimeout(2000);
        clientConfig.setSocketTimeout(5000);
        clientConfig.setMaxErrorRetry(0);
        return new COSClient(credentials, clientConfig);
    }

    @Bean
    @ConditionalOnMissingBean(ObjectStoragePort.class)
    @ConditionalOnProperty(prefix = "saasforge.file.storage", name = "provider", havingValue = "tencent-cos")
    public ObjectStoragePort tencentCosObjectStoragePort(COSClient fileTencentCosClient, FileProperties properties) {
        return new TencentCosObjectStoragePort(fileTencentCosClient, properties);
    }
}
