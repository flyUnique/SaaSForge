package io.saasforge.esign.application;

import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.esign.application.command.CreateEsignFlowCommand;
import io.saasforge.esign.application.command.EsignSignFieldCommand;
import io.saasforge.esign.application.command.EsignSignerCommand;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.esign.domain.EsignSubjectRef;
import io.saasforge.esign.domain.EsignSubjectRefType;
import io.saasforge.esign.port.EsignProviderSealBindingRepository;
import io.saasforge.esign.port.EsignProviderSubjectBindingRepository;
import io.saasforge.esign.support.FakeEsignFilePort;
import io.saasforge.esign.support.InMemoryEsignFlowRepository;
import io.saasforge.esign.support.InMemoryEsignSignFieldRepository;
import io.saasforge.esign.support.InMemoryEsignSignerRepository;
import io.saasforge.esign.support.RecordingAsyncJobRepository;
import io.saasforge.esign.support.TransactionAwareEsignFlowRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

@ExtendWith(OutputCaptureExtension.class)
class EsignApplicationServiceTest {

    private static final String DOCX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private final Clock clock = Clock.fixed(Instant.parse("2026-07-27T08:00:00Z"), ZoneOffset.UTC);
    private final AtomicLong ids = new AtomicLong(1000L);
    private InMemoryEsignFlowRepository flows;
    private InMemoryEsignSignerRepository signerRepository;
    private InMemoryEsignSignFieldRepository signFieldRepository;
    private RecordingAsyncJobRepository asyncJobs;

    @BeforeEach
    void setUp() {
        flows = new InMemoryEsignFlowRepository();
        signerRepository = new InMemoryEsignSignerRepository();
        signFieldRepository = new InMemoryEsignSignFieldRepository();
        asyncJobs = new RecordingAsyncJobRepository();
    }

    private static io.saasforge.asynctask.port.AsyncJobTrigger controlledThreadTrigger() {
        var trigger = org.mockito.Mockito.mock(io.saasforge.asynctask.port.AsyncJobTrigger.class);
        org.mockito.Mockito.when(trigger.supports(io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD))
                .thenReturn(true);
        return trigger;
    }

    @Test
    void createFlowPersistsMultipleSignersAndFields(CapturedOutput output) {
        EsignApplicationService service = service();

        EsignCreateFlowResult result = service.createFlow(new CreateEsignFlowCommand(
                sysUserContext(10L, 1L, "1"),
                "order",
                "123",
                "F202607300001",
                EsignSignMode.SEQUENTIAL,
                List.of(personSigner("customer_1001", 1), organizationSigner("company_2001", 2)),
                List.of(
                        coordinateField("customer_signature", "customer_1001", EsignSignAction.PERSON_SIGNATURE),
                        keywordField("company_seal", "company_2001", EsignSignAction.ORG_SEAL)
                ),
                Instant.parse("2026-08-03T10:00:00Z"),
                "order:123:agreement:v2"
        ));

        assertThat(result.status()).isEqualTo(EsignFlowStatus.PREPARING);
        EsignFlow savedFlow = flows.findById(10L, result.flowId()).orElseThrow();
        assertThat(savedFlow.signMode()).isEqualTo(EsignSignMode.SEQUENTIAL);
        assertThat(signerRepository.findByFlowId(10L, result.flowId()))
                .extracting(EsignSigner::signerKey)
                .containsExactly("customer_1001", "company_2001");
        assertThat(signFieldRepository.findByFlowId(10L, result.flowId()))
                .extracting(EsignSignField::fieldKey)
                .containsExactly("customer_signature", "company_seal");
        assertThat(signFieldRepository.findByFlowId(10L, result.flowId()).get(1).keywordOccurrence())
                .isEqualTo(2);
        assertThat(output.getOut())
                .contains("esignFlowCreated tenantId=10")
                .contains("flowId=" + result.flowId())
                .contains("provider=ESIGNBAO")
                .contains("bizType=order")
                .contains("bizId=123")
                .contains("signMode=SEQUENTIAL")
                .contains("signerCount=2")
                .contains("signFieldCount=2")
                .contains("prepareJobId=" + result.jobId())
                .contains("traceId=trace-esign")
                .doesNotContain("F202607300001")
                .doesNotContain("张三")
                .doesNotContain("13800000000")
                .doesNotContain("Example Limited");
    }

    @Test
    void getFlowReturnsStructuredSignerAndFieldData() {
        EsignApplicationService service = service();
        EsignCreateFlowResult created = service.createFlow(validCommand("get-flow"));

        EsignFlowView view = service.getFlow(sysUserContext(1L, 1L, "1"), created.flowId());

        assertThat(view.flowId()).isEqualTo(created.flowId());
        assertThat(view.signMode()).isEqualTo(EsignSignMode.PARALLEL);
        assertThat(view.signerRecords()).singleElement()
                .extracting(EsignSigner::signerKey)
                .isEqualTo("customer_1001");
        assertThat(view.signFieldRecords()).singleElement()
                .extracting(EsignSignField::fieldKey)
                .isEqualTo("customer_signature");
    }

    @Test
    void getFlowReportsNotFoundWithinTenant() {
        assertThatThrownBy(() -> service().getFlow(sysUserContext(1L, 1L, "1"), 404L))
                .isInstanceOf(EsignException.class)
                .satisfies(error -> assertThat(((EsignException) error).errorCode())
                        .isEqualTo("ESIGN_FLOW_NOT_FOUND"));
    }

    @Test
    void findsLatestFlowForBusinessReferenceWithinAppAndTenant() {
        EsignApplicationService service = service();
        EsignCreateFlowResult first = service.createFlow(validCommand("contract-attempt-1"));
        EsignCreateFlowResult latest = service.createFlow(validCommand("contract-attempt-2"));

        EsignFlowView view = service.findLatestFlow(
                sysUserContext(1L, 1L, "1"), "order", "123"
        ).orElseThrow();

        assertThat(view.flowId()).isEqualTo(latest.flowId()).isNotEqualTo(first.flowId());
        assertThat(view.status()).isEqualTo(EsignFlowStatus.PREPARING);
        assertThat(view.signerRecords()).singleElement();
    }

    @Test
    void createFlowRejectsDuplicateSignerKeys() {
        CreateEsignFlowCommand command = new CreateEsignFlowCommand(
                sysUserContext(1L, 1L, "1"),
                "order",
                "123",
                "F_SOURCE",
                EsignSignMode.PARALLEL,
                List.of(personSigner("customer_1001", 1), personSigner("customer_1001", 1)),
                List.of(coordinateField(
                        "customer_signature", "customer_1001", EsignSignAction.PERSON_SIGNATURE)),
                Instant.parse("2026-08-03T10:00:00Z"),
                "duplicate-signer"
        );

        assertThatThrownBy(() -> service().createFlow(command))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("signerKey must be unique");
    }

    @Test
    void createFlowRejectsDuplicateFieldKeys() {
        CreateEsignFlowCommand command = new CreateEsignFlowCommand(
                sysUserContext(1L, 1L, "1"),
                "order",
                "123",
                "F_SOURCE",
                EsignSignMode.PARALLEL,
                List.of(personSigner("customer_1001", 1)),
                List.of(
                        coordinateField("signature", "customer_1001", EsignSignAction.PERSON_SIGNATURE),
                        coordinateField("signature", "customer_1001", EsignSignAction.PERSON_SIGNATURE)
                ),
                Instant.parse("2026-08-03T10:00:00Z"),
                "duplicate-field"
        );

        assertThatThrownBy(() -> service().createFlow(command))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("fieldKey must be unique");
    }

    @Test
    void createFlowRejectsMissingSequentialOrder() {
        CreateEsignFlowCommand command = new CreateEsignFlowCommand(
                sysUserContext(1L, 1L, "1"),
                "order",
                "123",
                "F_SOURCE",
                EsignSignMode.SEQUENTIAL,
                List.of(personSigner("customer_1001", null)),
                List.of(coordinateField(
                        "customer_signature", "customer_1001", EsignSignAction.PERSON_SIGNATURE)),
                Instant.parse("2026-08-03T10:00:00Z"),
                "missing-order"
        );

        assertThatThrownBy(() -> service().createFlow(command))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("signOrder must be positive for sequential signing");
    }

    @Test
    void createFlowRejectsIncompatibleSignerAction() {
        CreateEsignFlowCommand command = new CreateEsignFlowCommand(
                sysUserContext(1L, 1L, "1"),
                "order",
                "123",
                "F_SOURCE",
                EsignSignMode.PARALLEL,
                List.of(personSigner("customer_1001", 1)),
                List.of(coordinateField("company_seal", "customer_1001", EsignSignAction.ORG_SEAL)),
                Instant.parse("2026-08-03T10:00:00Z"),
                "incompatible-action"
        );

        assertThatThrownBy(() -> service().createFlow(command))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("sign action is not compatible with signer type");
    }

    @Test
    void createFlowRejectsFieldBoundToUnknownSigner() {
        CreateEsignFlowCommand command = new CreateEsignFlowCommand(
                sysUserContext(1L, 1L, "1"),
                "order",
                "123",
                "F202607300001",
                EsignSignMode.PARALLEL,
                List.of(personSigner("customer_1001", 1)),
                List.of(coordinateField("unknown_signature", "unknown", EsignSignAction.PERSON_SIGNATURE)),
                Instant.parse("2026-08-03T10:00:00Z"),
                "order:123:bad-field"
        );

        assertThatThrownBy(() -> service().createFlow(command))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("signerKey does not match any signer");
    }

    @Test
    void createFlowRejectsRequiredSignerWithoutField() {
        CreateEsignFlowCommand command = new CreateEsignFlowCommand(
                sysUserContext(1L, 1L, "1"),
                "order",
                "123",
                "F202607300001",
                EsignSignMode.SEQUENTIAL,
                List.of(personSigner("customer_1001", 1), organizationSigner("company_2001", 2)),
                List.of(coordinateField("customer_signature", "customer_1001", EsignSignAction.PERSON_SIGNATURE)),
                Instant.parse("2026-08-03T10:00:00Z"),
                "order:123:missing-field"
        );

        assertThatThrownBy(() -> service().createFlow(command))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("required signer must have at least one sign field");
    }

    @Test
    void signFieldCommandRejectsMissingOrNonPositiveKeywordOccurrence() {
        assertThatThrownBy(() -> new EsignSignFieldCommand(
                "company_seal", "company_2001", EsignSignAction.ORG_SEAL,
                io.saasforge.esign.domain.EsignSignFieldPositionType.KEYWORD,
                null, null, null, "120", "50", "Company Seal", null, null, null
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("keywordOccurrence must be positive for keyword position");
        assertThatThrownBy(() -> new EsignSignFieldCommand(
                "company_seal", "company_2001", EsignSignAction.ORG_SEAL,
                io.saasforge.esign.domain.EsignSignFieldPositionType.KEYWORD,
                null, null, null, "120", "50", "Company Seal", null, null, 0
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("keywordOccurrence must be positive for keyword position");
    }

    @Test
    void createFlowPersistsPreparingFlowAndSubmitsPrepareJob() {
        EsignApplicationService service = service();
        SecurityContext context = sysUserContext(1L, 1L, "1");

        EsignCreateFlowResult result = service.createFlow(new CreateEsignFlowCommand(
                context,
                "order",
                "123",
                "F_SOURCE",
                EsignSignMode.PARALLEL,
                List.of(personSigner("customer_1001", 1)),
                List.of(coordinateField("customer_signature", "customer_1001", EsignSignAction.PERSON_SIGNATURE)),
                Instant.parse("2026-08-03T10:00:00Z"),
                "order:123:service-agreement:v1"
        ));

        assertThat(result.status()).isEqualTo(EsignFlowStatus.PREPARING);
        assertThat(result.jobId()).isNotNull();
        EsignFlow saved = flows.findById(1L, result.flowId()).orElseThrow();
        assertThat(saved.sourceAppId()).isEqualTo(1L);
        assertThat(signerRepository.findByFlowId(1L, result.flowId())).singleElement()
                .extracting(EsignSigner::mobile).isEqualTo("13800000000");
        assertThat(asyncJobs.submitted()).singleElement().satisfies(job -> {
            assertThat(job.tenantId()).isEqualTo(1L);
            assertThat(job.sourceAppId()).isEqualTo(1L);
            assertThat(job.jobType()).isEqualTo("esign_prepare_flow");
            assertThat(job.bizType()).isEqualTo("esign_flow");
            assertThat(job.bizId()).isEqualTo(String.valueOf(result.flowId()));
            assertThat(job.payload()).containsExactlyEntriesOf(java.util.Map.of(
                    "flowId", String.valueOf(result.flowId()),
                    "providerSmsNoticeEnabled", "true"
            ));
            assertThat(job.maxAttempts()).isEqualTo(3);
            assertThat(job.idempotencyKey()).isEqualTo("esign_prepare_flow:" + result.flowId());
            assertThat(job.triggerMode()).isEqualTo(AsyncJobTriggerMode.THREAD);
            assertThat(job.priority()).isZero();
        });
    }

    @Test
    void createFlowAcceptsDocxSourceFileBeforeSubmittingPrepareJob() {
        EsignApplicationService service = serviceWithSourceContentType(DOCX_CONTENT_TYPE);

        EsignCreateFlowResult result = service.createFlow(validCommand("docx-source"));

        assertThat(result.status()).isEqualTo(EsignFlowStatus.PREPARING);
        EsignFlow saved = flows.findByIdempotencyKey(1L, "docx-source").orElseThrow();
        assertThat(saved.sourceFileCode()).isEqualTo("F_SOURCE");
        assertThat(asyncJobs.submitted()).singleElement()
                .extracting(job -> job.bizId())
                .isEqualTo(String.valueOf(saved.id()));
    }

    @Test
    void createFlowIsIdempotentPerTenantAndKey() {
        EsignCreateFlowResult first = service().createFlow(validCommand("idem-1"));
        EsignCreateFlowResult second = service().createFlow(validCommand("idem-1"));

        assertThat(second.flowId()).isEqualTo(first.flowId());
        assertThat(asyncJobs.submitted()).hasSize(1);
    }

    @Test
    void createFlowRejectsBlankSourceFileCodeBeforeSubmittingJob() {
        CreateEsignFlowCommand command = validCommand("idem-2").withSourceFileCode(" ");

        assertThatThrownBy(() -> service().createFlow(command))
                .isInstanceOf(EsignException.class);
        assertThat(asyncJobs.submitted()).isEmpty();
    }

    @Test
    void createFlowRejectsUnsupportedSourceFileBeforePersistenceAndJobSubmission() {
        EsignApplicationService service = serviceWithSourceContentType("text/plain");

        assertThatThrownBy(() -> service.createFlow(validCommand("unsupported-source")))
                .isInstanceOf(EsignException.class);
        assertThat(flows.findByIdempotencyKey(1L, "unsupported-source")).isEmpty();
        assertThat(asyncJobs.submitted()).isEmpty();
    }

    @Test
    void missingBindingFailsBeforeFlowIsInserted() {
        EsignProviderBindingResolver resolver = new EsignProviderBindingResolver(
                mock(EsignProviderSubjectBindingRepository.class), mock(EsignProviderSealBindingRepository.class));
        EsignApplicationService service = serviceWithResolver(resolver);
        EsignSignerCommand signer = new EsignSignerCommand(
                "company_2001", EsignSignerType.ORGANIZATION, "COMPANY", null, null, null,
                "Example Limited", "70000000", null, "李四", "13900000000", "company", "2001", 1, true,
                null,
                new EsignSubjectRef(EsignSubjectRefType.CONTRACT_SIGNING_ENTITY, "1101"),
                null
        );
        CreateEsignFlowCommand command = new CreateEsignFlowCommand(
                sysUserContext(1L, 1L, "1"), "order", "123", "F_SOURCE", EsignSignMode.PARALLEL,
                List.of(signer),
                List.of(coordinateField("company_seal", "company_2001", EsignSignAction.ORG_SEAL)),
                Instant.parse("2026-08-03T10:00:00Z"), "missing-organization-binding"
        );

        assertThatThrownBy(() -> service.createFlow(command))
                .isInstanceOf(EsignException.class)
                .hasMessageContaining("provider organization binding is unavailable");
        assertThat(flows.findByIdempotencyKey(1L, "missing-organization-binding")).isEmpty();
    }

    @Test
    void createFlowRollsBackPersistedFlowWhenJobSubmissionFails() {
        TransactionAwareEsignFlowRepository transactionalFlows = new TransactionAwareEsignFlowRepository();
        EsignApplicationService service = new EsignApplicationService(
                transactionalFlows,
                signerRepository,
                signFieldRepository,
                new FakeEsignFilePort(),
                new AsyncJobService(new RecordingAsyncJobRepository(true), ids::incrementAndGet, clock, controlledThreadTrigger()),
                emptyBindingResolver(),
                ids::incrementAndGet,
                ids::incrementAndGet,
                ids::incrementAndGet,
                clock
        );

        assertThatThrownBy(() -> new TransactionTemplate(new TestTransactionManager())
                .executeWithoutResult(status -> service.createFlow(validCommand("job-failure"))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(transactionalFlows.findByIdempotencyKey(1L, "job-failure")).isEmpty();
    }

    private EsignApplicationService service() {
        return serviceWithSourceContentType("application/pdf");
    }

    private EsignApplicationService serviceWithSourceContentType(String sourceContentType) {
        return serviceWithResolverAndSourceContentType(emptyBindingResolver(), sourceContentType);
    }

    private EsignApplicationService serviceWithResolver(EsignProviderBindingResolver bindingResolver) {
        return serviceWithResolverAndSourceContentType(bindingResolver, "application/pdf");
    }

    private EsignApplicationService serviceWithResolverAndSourceContentType(
            EsignProviderBindingResolver bindingResolver,
            String sourceContentType
    ) {
        return new EsignApplicationService(
                flows,
                signerRepository,
                signFieldRepository,
                new FakeEsignFilePort(sourceContentType),
                new AsyncJobService(asyncJobs, ids::incrementAndGet, clock, controlledThreadTrigger()),
                bindingResolver,
                ids::incrementAndGet,
                ids::incrementAndGet,
                ids::incrementAndGet,
                clock
        );
    }

    private static EsignProviderBindingResolver emptyBindingResolver() {
        return new EsignProviderBindingResolver(
                mock(EsignProviderSubjectBindingRepository.class),
                mock(EsignProviderSealBindingRepository.class)
        );
    }

    private static CreateEsignFlowCommand validCommand(String idempotencyKey) {
        return new CreateEsignFlowCommand(
                sysUserContext(1L, 1L, "1"),
                "order",
                "123",
                "F_SOURCE",
                EsignSignMode.PARALLEL,
                List.of(personSigner("customer_1001", 1)),
                List.of(coordinateField("customer_signature", "customer_1001", EsignSignAction.PERSON_SIGNATURE)),
                Instant.parse("2026-08-03T10:00:00Z"),
                idempotencyKey
        );
    }

    private static EsignSignerCommand personSigner(String signerKey, Integer signOrder) {
        return new EsignSignerCommand(
                signerKey, EsignSignerType.PERSON, "CUSTOMER", "张三", "13800000000", null,
                null, null, null, null, null, "customer", "1001", signOrder, true,
                null, null, null
        );
    }

    private static EsignSignerCommand organizationSigner(String signerKey, int signOrder) {
        return new EsignSignerCommand(
                signerKey, EsignSignerType.ORGANIZATION, "COMPANY", null, null, null,
                "Example Limited", "70000000", null, "李四", "13900000000", "company", "2001", signOrder, true,
                null, null, null
        );
    }

    private static EsignSignFieldCommand coordinateField(
            String fieldKey, String signerKey, EsignSignAction action
    ) {
        return new EsignSignFieldCommand(
                fieldKey, signerKey, action, io.saasforge.esign.domain.EsignSignFieldPositionType.COORDINATE,
                1, "120.00", "650.00", "120.00", "50.00", null, null, null, null
        );
    }

    private static EsignSignFieldCommand keywordField(String fieldKey, String signerKey, EsignSignAction action) {
        return new EsignSignFieldCommand(
                fieldKey, signerKey, action, io.saasforge.esign.domain.EsignSignFieldPositionType.KEYWORD,
                null, null, null, "120.00", "50.00", "For and on behalf of", "20.00", "0.00", 2
        );
    }

    private static SecurityContext sysUserContext(Long tenantId, Long appId, String userId) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "PLATFORM", "Tenant " + tenantId, 0L),
                new AppContext(appId, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, Long.valueOf(userId), "user-" + userId, "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(),
                "trace-esign"
        );
    }

    private static final class TestTransactionManager extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
