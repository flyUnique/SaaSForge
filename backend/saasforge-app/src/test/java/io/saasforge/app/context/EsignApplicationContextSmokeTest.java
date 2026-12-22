package io.saasforge.app.context;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.contract.adapter.esign.ContractEsignEventListener;
import io.saasforge.contract.adapter.messaging.ContractGenerateJobHandler;
import io.saasforge.contract.application.ContractApplicationService;
import io.saasforge.contract.application.ContractGenerationApplicationService;
import io.saasforge.contract.application.ContractSigningApplicationService;
import io.saasforge.contract.application.ContractSigningIdentityApplicationService;
import io.saasforge.contract.application.ContractTemplateApplicationService;
import io.saasforge.esign.adapter.file.FileModuleEsignFilePort;
import io.saasforge.esign.adapter.messaging.EsignArchiveSignedFileJobHandler;
import io.saasforge.esign.adapter.messaging.EsignPrepareFlowFailureHook;
import io.saasforge.esign.adapter.messaging.EsignPrepareFlowJobHandler;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoProviderPort;
import io.saasforge.esign.application.EsignApplicationService;
import io.saasforge.esign.application.EsignCallbackApplicationService;
import io.saasforge.esign.application.EsignProviderBindingApplicationService;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.port.EsignFilePort;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignSignFieldRepository;
import io.saasforge.esign.port.EsignSignerRepository;
import io.saasforge.event.publisher.EventPublisher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = SaaSForgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "saasforge.esign.provider=esignbao",
                "saasforge.esign.esignbao.base-url=https://esignbao.test",
                "saasforge.esign.esignbao.app-id=test-app",
                "saasforge.esign.esignbao.app-secret=test-secret",
                "saasforge.esign.esignbao.callback-secret=test-callback-secret",
                "saasforge.esign.esignbao.notify-url=https://saasforge.test/api/v1/esign/providers/esignbao/callback"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class EsignApplicationContextSmokeTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private ApplicationContext context;

    @Autowired
    private EsignSignFieldRepository signFieldRepository;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void registersEsignProviderServicesAndAsyncHandlersInApplicationContext() {
        assertThat(context.getBeansOfType(EsignApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(EsignCallbackApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(EsignProviderBindingApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(EsignSignerRepository.class)).hasSize(1);
        assertThat(context.getBeansOfType(EsignSignFieldRepository.class)).hasSize(1);
        assertThat(context.getBeansOfType(EsignProviderPort.class)).hasSize(1);
        assertThat(context.getBean(EsignProviderPort.class)).isInstanceOf(EsignbaoProviderPort.class);
        assertThat(context.getBeansOfType(EsignFilePort.class)).hasSize(1);
        assertThat(context.getBean(EsignFilePort.class)).isInstanceOf(FileModuleEsignFilePort.class);
        assertThat(context.getBeansOfType(EventPublisher.class)).hasSize(1);
        assertThat(context.getBeansOfType(EsignPrepareFlowJobHandler.class)).hasSize(1);
        assertThat(context.getBeansOfType(EsignPrepareFlowFailureHook.class)).hasSize(1);
        assertThat(context.getBeansOfType(EsignArchiveSignedFileJobHandler.class)).hasSize(1);
        assertThat(context.getBeansOfType(ContractSigningIdentityApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ContractTemplateApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ContractApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ContractGenerationApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ContractSigningApplicationService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ContractGenerateJobHandler.class)).hasSize(1);
        assertThat(context.getBeansOfType(ContractEsignEventListener.class)).hasSize(1);
    }

    @Test
    void roundTripsKeywordOccurrenceAndCoordinateNullThroughPostgresAndMybatis() {
        Long tenantId = 2_026_081_101L;
        Long flowId = 2_026_081_102L;
        Instant now = Instant.parse("2026-08-11T03:45:00Z");
        EsignSignField keyword = EsignSignField.create(
                2_026_081_103L, tenantId, 1L, flowId, 2_026_081_105L, "company_seal",
                EsignSignAction.ORG_SEAL, EsignSignFieldPositionType.KEYWORD,
                null, null, null, "120.0000", "50.0000", "Company Seal", "10.0000", "-2.0000", 2, now
        );
        EsignSignField coordinate = EsignSignField.create(
                2_026_081_104L, tenantId, 1L, flowId, 2_026_081_106L, "director_signature",
                EsignSignAction.PERSON_SIGNATURE, EsignSignFieldPositionType.COORDINATE,
                1, "10.0000", "20.0000", "100.0000", "40.0000", null, null, null, null, now
        );

        signFieldRepository.saveAll(List.of(keyword, coordinate));

        assertThat(signFieldRepository.findByFlowId(tenantId, flowId))
                .extracting(
                        EsignSignField::id,
                        EsignSignField::tenantId,
                        EsignSignField::sourceAppId,
                        EsignSignField::flowId,
                        EsignSignField::signerId,
                        EsignSignField::fieldKey,
                        EsignSignField::action,
                        EsignSignField::positionType,
                        EsignSignField::pageNo,
                        EsignSignField::x,
                        EsignSignField::y,
                        EsignSignField::width,
                        EsignSignField::height,
                        EsignSignField::keyword,
                        EsignSignField::keywordOffsetX,
                        EsignSignField::keywordOffsetY,
                        EsignSignField::keywordOccurrence
                )
                .containsExactly(
                        tuple(
                                keyword.id(), tenantId, 1L, flowId, keyword.signerId(), "company_seal",
                                EsignSignAction.ORG_SEAL, EsignSignFieldPositionType.KEYWORD,
                                null, null, null, "120.0000", "50.0000", "Company Seal",
                                "10.0000", "-2.0000", 2
                        ),
                        tuple(
                                coordinate.id(), tenantId, 1L, flowId, coordinate.signerId(),
                                "director_signature", EsignSignAction.PERSON_SIGNATURE,
                                EsignSignFieldPositionType.COORDINATE,
                                1, "10.0000", "20.0000", "100.0000", "40.0000", null, null, null, null
                        )
                );
    }
}
