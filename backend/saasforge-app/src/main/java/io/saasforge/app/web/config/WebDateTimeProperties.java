package io.saasforge.app.web.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

@ConfigurationProperties(prefix = "saasforge.web")
public class WebDateTimeProperties {

    private String timeZone = "Asia/Shanghai";
    private String datetimeFormat = "yyyy-MM-dd HH:mm:ss";

    public ZoneId zoneId() {
        return ZoneId.of(timeZone);
    }

    public DateTimeFormatter dateTimeFormatter() {
        return DateTimeFormatter.ofPattern(datetimeFormat).withZone(zoneId());
    }

    public String getTimeZone() {
        return timeZone;
    }

    public void setTimeZone(String timeZone) {
        this.timeZone = timeZone;
    }

    public String getDatetimeFormat() {
        return datetimeFormat;
    }

    public void setDatetimeFormat(String datetimeFormat) {
        this.datetimeFormat = datetimeFormat;
    }
}
