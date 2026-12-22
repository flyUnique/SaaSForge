package io.saasforge.esign.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.esign.adapter.messaging.EsignArchiveSignedFileJobHandler;
import io.saasforge.esign.adapter.messaging.EsignPrepareFlowFailureHook;
import io.saasforge.esign.adapter.messaging.EsignPrepareFlowJobHandler;
import io.saasforge.esign.application.EsignApplicationService;
import io.saasforge.esign.application.EsignArchivePublicationApplicationService;
import io.saasforge.esign.application.EsignDocumentConversionApplicationService;
import io.saasforge.esign.application.EsignCallbackApplicationService;
import io.saasforge.esign.application.EsignProviderBindingApplicationService;
import io.saasforge.esign.application.EsignProviderBindingResolver;
import io.saasforge.esign.application.EsignProviderPreparationApplicationService;
import io.saasforge.esign.port.EsignBindingSubjectResolverPort;
import io.saasforge.esign.port.EsignCallbackRecordRepository;
import io.saasforge.esign.port.EsignFilePort;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.esign.port.EsignDocumentProviderPort;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignProviderSealBindingRepository;
import io.saasforge.esign.port.EsignProviderSubjectBindingRepository;
import io.saasforge.esign.port.EsignSignFieldRepository;
import io.saasforge.esign.port.EsignSignerRepository;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.pdf.autoconfigure.PdfRuntimeAutoConfiguration;
import io.saasforge.pdf.port.PdfDocumentInspectionPort;
import io.saasforge.security.AppContextResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;

import java.time.Clock;
import java.util.List;

@AutoConfiguration(after = {
        AsyncTaskRuntimeAutoConfiguration.class,
        EsignPersistenceAutoConfiguration.class,
        EsignProviderBindingResolverAutoConfiguration.class,
        EsignProviderAutoConfiguration.class,
        EsignFileAdapterAutoConfiguration.class,
        PdfRuntimeAutoConfiguration.class,
        EventRuntimeAutoConfiguration.class
})
public class EsignRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnBean({
            AsyncJobRepository.class,
            AsyncJobProgressService.class,
            EsignDocumentProviderPort.class,
            PdfDocumentInspectionPort.class,
            Clock.class
    })
    @ConditionalOnMissingBean(EsignDocumentConversionApplicationService.class)
    EsignDocumentConversionApplicationService esignDocumentConversionApplicationService(
            AsyncJobRepository repository,
            AsyncJobProgressService progressService,
            EsignDocumentProviderPort provider,
            PdfDocumentInspectionPort pdfInspection,
            Clock clock
    ) {
        return new EsignDocumentConversionApplicationService(
                repository, progressService, provider, pdfInspection, clock);
    }

    @Bean
    @ConditionalOnBean({
            EsignProviderSubjectBindingRepository.class,
            EsignProviderSealBindingRepository.class,
            EsignBindingSubjectResolverPort.class,
            Clock.class
    })
    @ConditionalOnMissingBean(EsignProviderBindingApplicationService.class)
    EsignProviderBindingApplicationService esignProviderBindingApplicationService(
            EsignProviderSubjectBindingRepository subjectRepository,
            EsignProviderSealBindingRepository sealRepository,
            EsignBindingSubjectResolverPort subjectResolver,

            Clock clock
    ) {
        return new EsignProviderBindingApplicationService(
                subjectRepository,
                sealRepository,
                subjectResolver,
                MybatisPlusIdGenerator::nextId,
                clock
        );
    }

    @Bean
    @ConditionalOnBean({EsignFlowRepository.class, EsignSignerRepository.class, EventPublisher.class, Clock.class})
    @ConditionalOnMissingBean(EsignProviderPreparationApplicationService.class)
    EsignProviderPreparationApplicationService esignProviderPreparationApplicationService(
            EsignFlowRepository flowRepository,
            EsignSignerRepository signerRepository,
            @Lazy EventPublisher eventPublisher,
            Clock clock
    ) {
        return new EsignProviderPreparationApplicationService(flowRepository, signerRepository, eventPublisher, clock);
    }

    @Bean
    @ConditionalOnBean({
            AsyncJobService.class,
            AsyncJobControlService.class,
            EsignFlowRepository.class,
            EsignSignerRepository.class,
            EsignSignFieldRepository.class,
            EsignFilePort.class,
            EsignProviderBindingResolver.class,
            EsignProviderPort.class,
            EventPublisher.class,
            Clock.class
    })
    @ConditionalOnMissingBean(EsignApplicationService.class)
    EsignApplicationService esignApplicationService(
            EsignFlowRepository flowRepository,
            EsignSignerRepository signerRepository,
            EsignSignFieldRepository signFieldRepository,
            EsignFilePort filePort,
            AsyncJobService asyncJobService,
            AsyncJobControlService asyncJobControlService,
            EsignProviderBindingResolver bindingResolver,
            List<EsignProviderPort> providerPorts,
            @Lazy EventPublisher eventPublisher,
            Clock clock
    ) {
        return new EsignApplicationService(
                flowRepository,
                signerRepository,
                signFieldRepository,
                filePort,
                asyncJobService,
                bindingResolver,
                MybatisPlusIdGenerator::nextId,
                MybatisPlusIdGenerator::nextId,
                MybatisPlusIdGenerator::nextId,
                clock,
                asyncJobControlService,
                providerPorts,
                eventPublisher
        );
    }

    @Bean
    @ConditionalOnBean({
            EsignFlowRepository.class,
            EsignSignerRepository.class,
            EsignSignFieldRepository.class,
            EsignFilePort.class,
            EsignProviderPort.class,
            Clock.class
    })
    @ConditionalOnMissingBean(EsignPrepareFlowJobHandler.class)
    EsignPrepareFlowJobHandler esignPrepareFlowJobHandler(
            EsignFlowRepository flowRepository,
            EsignSignerRepository signerRepository,
            EsignSignFieldRepository signFieldRepository,
            EsignProviderPreparationApplicationService providerPreparationService,
            EsignFilePort filePort,
            EsignProviderPort providerPort,
            AppContextResolver appContextResolver
    ) {
        return new EsignPrepareFlowJobHandler(
                flowRepository, signerRepository, signFieldRepository, providerPreparationService, filePort, providerPort,
                appContextResolver);
    }

    @Bean
    @ConditionalOnBean({EsignFlowRepository.class, EventPublisher.class, Clock.class, AppContextResolver.class})
    @ConditionalOnMissingBean(EsignPrepareFlowFailureHook.class)
    EsignPrepareFlowFailureHook esignPrepareFlowFailureHook(
            EsignFlowRepository flowRepository,
            @Lazy EventPublisher eventPublisher,
            Clock clock,
            AppContextResolver appContextResolver
    ) {
        return new EsignPrepareFlowFailureHook(flowRepository, eventPublisher, clock, appContextResolver);
    }

    @Bean
    @ConditionalOnBean({
            AsyncJobService.class,
            EsignFlowRepository.class,
            EsignSignerRepository.class,
            EsignCallbackRecordRepository.class,
            EsignProviderPort.class,
            EventPublisher.class,
            AppContextResolver.class,
            Clock.class
    })
    @ConditionalOnMissingBean(EsignCallbackApplicationService.class)
    EsignCallbackApplicationService esignCallbackApplicationService(
            EsignFlowRepository flowRepository,
            EsignSignerRepository signerRepository,
            EsignCallbackRecordRepository callbackRecordRepository,
            AsyncJobService asyncJobService,
            List<EsignProviderPort> providerPorts,
            @Lazy EventPublisher eventPublisher,
            AppContextResolver appContextResolver,
            Clock clock
    ) {
        return new EsignCallbackApplicationService(
                flowRepository,
                signerRepository,
                callbackRecordRepository,
                asyncJobService,
                providerPorts,
                eventPublisher,
                appContextResolver,
                MybatisPlusIdGenerator::nextId,
                clock
        );
    }

    @Bean
    @ConditionalOnBean({EsignFlowRepository.class, AsyncJobRepository.class, EventPublisher.class, Clock.class})
    @ConditionalOnMissingBean(EsignArchivePublicationApplicationService.class)
    EsignArchivePublicationApplicationService esignArchivePublication(AsyncJobRepository jobs, EsignFlowRepository flows,
            @Lazy EventPublisher events, Clock clock) {
        return new EsignArchivePublicationApplicationService(jobs, flows, events, clock);
    }

    @Bean
    @ConditionalOnBean({EsignFlowRepository.class, EsignFilePort.class, EsignProviderPort.class,
            AsyncJobRepository.class, EventPublisher.class, Clock.class})
    @ConditionalOnMissingBean(EsignArchiveSignedFileJobHandler.class)
    EsignArchiveSignedFileJobHandler esignArchiveSignedFileJobHandler(EsignFlowRepository flowRepository, EsignFilePort filePort,
            EsignProviderPort providerPort, EsignArchivePublicationApplicationService publication, AppContextResolver appContextResolver) {
        return new EsignArchiveSignedFileJobHandler(flowRepository, filePort, providerPort, publication, appContextResolver);
    }
}
