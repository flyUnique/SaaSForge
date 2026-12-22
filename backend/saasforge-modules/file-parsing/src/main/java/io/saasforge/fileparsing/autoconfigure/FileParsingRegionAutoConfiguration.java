package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.region.QrAnchorFileParseRegionDetector;
import io.saasforge.fileparsing.adapter.region.WhitespaceFileParseRegionDetector;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = FileParsingRuntimeAutoConfiguration.class)
public class FileParsingRegionAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    WhitespaceFileParseRegionDetector whitespaceFileParseRegionDetector() { return new WhitespaceFileParseRegionDetector(); }
    @Bean @ConditionalOnMissingBean
    QrAnchorFileParseRegionDetector qrAnchorFileParseRegionDetector() { return new QrAnchorFileParseRegionDetector(); }

}
