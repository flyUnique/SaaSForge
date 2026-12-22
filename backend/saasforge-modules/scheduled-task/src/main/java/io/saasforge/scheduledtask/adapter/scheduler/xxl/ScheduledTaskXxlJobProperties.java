package io.saasforge.scheduledtask.adapter.scheduler.xxl;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("saasforge.scheduled-task.xxl-job")
public class ScheduledTaskXxlJobProperties {

    private boolean enabled;
    private Admin admin = new Admin();
    private Executor executor = new Executor();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Admin getAdmin() {
        return admin;
    }

    public void setAdmin(Admin admin) {
        this.admin = admin;
    }

    public Executor getExecutor() {
        return executor;
    }

    public void setExecutor(Executor executor) {
        this.executor = executor;
    }

    public static class Admin {

        private String addresses;
        private String username;
        private String password;
        private Duration timeout = Duration.ofSeconds(3);
        private Integer jobGroupId;
        private String author = "saasforge";
        private boolean removeOnUnregister;

        public String getAddresses() {
            return addresses;
        }

        public void setAddresses(String addresses) {
            this.addresses = addresses;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public Duration getTimeout() {
            return timeout;
        }

        public void setTimeout(Duration timeout) {
            this.timeout = timeout;
        }

        public Integer getJobGroupId() {
            return jobGroupId;
        }

        public void setJobGroupId(Integer jobGroupId) {
            this.jobGroupId = jobGroupId;
        }

        public String getAuthor() {
            return author;
        }

        public void setAuthor(String author) {
            this.author = author;
        }

        public boolean isRemoveOnUnregister() {
            return removeOnUnregister;
        }

        public void setRemoveOnUnregister(boolean removeOnUnregister) {
            this.removeOnUnregister = removeOnUnregister;
        }
    }

    public static class Executor {

        private String appname = "saasforge-scheduled-task";
        private String address;
        private String ip;
        private int port = 9999;
        private String accessToken;
        private String logPath = "/tmp/saasforge/xxl-job";
        private int logRetentionDays = 30;
        private String handlerName = XxlJobScheduledTaskHandler.HANDLER_NAME;

        public String getAppname() {
            return appname;
        }

        public void setAppname(String appname) {
            this.appname = appname;
        }

        public String getAddress() {
            return address;
        }

        public void setAddress(String address) {
            this.address = address;
        }

        public String getIp() {
            return ip;
        }

        public void setIp(String ip) {
            this.ip = ip;
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public String getAccessToken() {
            return accessToken;
        }

        public void setAccessToken(String accessToken) {
            this.accessToken = accessToken;
        }

        public String getLogPath() {
            return logPath;
        }

        public void setLogPath(String logPath) {
            this.logPath = logPath;
        }

        public int getLogRetentionDays() {
            return logRetentionDays;
        }

        public void setLogRetentionDays(int logRetentionDays) {
            this.logRetentionDays = logRetentionDays;
        }

        public String getHandlerName() {
            return handlerName;
        }

        public void setHandlerName(String handlerName) {
            this.handlerName = handlerName;
        }
    }
}
