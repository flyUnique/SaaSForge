package io.saasforge.file.application;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "saasforge.file")
public class FileProperties {

    private String objectKeyPrefix = "{tenantCode}/{yyyy}/{MM}/{dd}";
    private Duration presignedUploadTtl = Duration.ofMinutes(15);
    private Duration presignedAccessTtl = Duration.ofMinutes(5);
    private long maxSizeBytes = 25L * 1024 * 1024;
    private Storage storage = new Storage();

    public String getObjectKeyPrefix() {
        return objectKeyPrefix;
    }

    public void setObjectKeyPrefix(String objectKeyPrefix) {
        this.objectKeyPrefix = objectKeyPrefix;
    }

    public Duration getPresignedUploadTtl() {
        return presignedUploadTtl;
    }

    public void setPresignedUploadTtl(Duration presignedUploadTtl) {
        this.presignedUploadTtl = presignedUploadTtl;
    }

    public Duration getPresignedAccessTtl() {
        return presignedAccessTtl;
    }

    public void setPresignedAccessTtl(Duration presignedAccessTtl) {
        this.presignedAccessTtl = presignedAccessTtl;
    }

    public long getMaxSizeBytes() {
        return maxSizeBytes;
    }

    public void setMaxSizeBytes(long maxSizeBytes) {
        if (maxSizeBytes < 1) {
            throw new IllegalArgumentException("file maxSizeBytes must be positive");
        }
        this.maxSizeBytes = maxSizeBytes;
    }

    public Storage getStorage() {
        return storage;
    }

    public void setStorage(Storage storage) {
        this.storage = storage;
    }

    public static class Storage {

        private String provider = "minio";
        private String endpoint = "http://localhost:9000";
        private String region = "ap-hongkong";
        private String minioRegion;
        public String getMinioRegion() {
            return minioRegion;
        }

        public void setMinioRegion(String value) {
            minioRegion = value;
        }

        private String bucket = "saasforge";
        private String accessKey = "CHANGE_ME_STORAGE_ACCESS_KEY";
        private String secretKey = "CHANGE_ME_STORAGE_SECRET_KEY";
        private boolean pathStyleAccess = true;

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public String getEndpoint() {
            return endpoint;
        }

        public void setEndpoint(String endpoint) {
            this.endpoint = endpoint;
        }

        public String getRegion() {
            return region;
        }

        public void setRegion(String region) {
            this.region = region;
        }

        public String getBucket() {
            return bucket;
        }

        public void setBucket(String bucket) {
            this.bucket = bucket;
        }

        public String getAccessKey() {
            return accessKey;
        }

        public void setAccessKey(String accessKey) {
            this.accessKey = accessKey;
        }

        public String getSecretKey() {
            return secretKey;
        }

        public void setSecretKey(String secretKey) {
            this.secretKey = secretKey;
        }

        public boolean isPathStyleAccess() {
            return pathStyleAccess;
        }

        public void setPathStyleAccess(boolean pathStyleAccess) {
            this.pathStyleAccess = pathStyleAccess;
        }
    }
}
