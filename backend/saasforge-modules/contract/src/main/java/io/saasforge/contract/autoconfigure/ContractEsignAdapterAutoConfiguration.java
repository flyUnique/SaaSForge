package io.saasforge.contract.autoconfigure;

import io.saasforge.contract.adapter.esign.EsignModuleContractPdfConversionPort;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.esign.application.EsignDocumentConversionApplicationService;
import io.saasforge.esign.autoconfigure.EsignRuntimeAutoConfiguration;
import io.saasforge.pdf.autoconfigure.PdfRuntimeAutoConfiguration;
import io.saasforge.pdf.port.PdfDocumentInspectionPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        after = {
                EsignRuntimeAutoConfiguration.class,
                PdfRuntimeAutoConfiguration.class
        },
        before = {
                ContractManagementAutoConfiguration.class,
                ContractRuntimeAutoConfiguration.class
        }
)
public class ContractEsignAdapterAutoConfiguration {

    @Bean
    @ConditionalOnBean({
            EsignDocumentConversionApplicationService.class,
            PdfDocumentInspectionPort.class
    })
    @ConditionalOnMissingBean(ContractPdfConversionPort.class)
    EsignModuleContractPdfConversionPort contractPdfConversionPort(
            EsignDocumentConversionApplicationService conversionService,
            PdfDocumentInspectionPort inspectionPort
    ) {
        return new EsignModuleContractPdfConversionPort(conversionService, inspectionPort);
    }
}
