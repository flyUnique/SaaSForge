package io.saasforge.contract.autoconfigure;

import io.saasforge.contract.adapter.pdf.LocalContractPdfConversionPort;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.pdf.autoconfigure.PdfRuntimeAutoConfiguration;
import io.saasforge.pdf.port.PdfDocumentInspectionPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={ContractEsignAdapterAutoConfiguration.class,PdfRuntimeAutoConfiguration.class},before={ContractManagementAutoConfiguration.class,ContractRuntimeAutoConfiguration.class,ContractInstallationPreviewExecutionAutoConfiguration.class})
@ConditionalOnBean(PdfDocumentInspectionPort.class)
public class ContractLocalPdfAutoConfiguration {
    @Bean @ConditionalOnMissingBean(ContractPdfConversionPort.class)
    ContractPdfConversionPort localContractPdfConversionPort(PdfDocumentInspectionPort inspection) { return new LocalContractPdfConversionPort(inspection); }
}
