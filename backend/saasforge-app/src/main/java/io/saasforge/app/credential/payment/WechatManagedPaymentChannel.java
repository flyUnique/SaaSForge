package io.saasforge.app.credential.payment;

import com.wechat.pay.java.core.Config;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.common.crypto.RsaPrivateKeyOperations;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.payment.adapter.channel.wechat.WechatJsapiGateway;
import io.saasforge.payment.adapter.channel.wechat.WechatJsapiLaunchParams;
import io.saasforge.payment.adapter.channel.wechat.WechatJsapiPaymentChannelAdapter;
import io.saasforge.payment.adapter.channel.wechat.WechatPaySdkCryptography;
import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.domain.PaymentAttemptStatus;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.domain.PaymentStatus;
import io.saasforge.payment.port.PaymentChannelCloseRequest;
import io.saasforge.payment.port.PaymentChannelPort;
import io.saasforge.payment.port.PaymentChannelQuery;
import io.saasforge.payment.port.PaymentChannelStartRequest;
import io.saasforge.payment.port.PaymentChannelStartResult;
import io.saasforge.payment.port.PaymentNotificationRequest;
import io.saasforge.payment.port.PaymentTransactionSnapshot;
import io.saasforge.payment.port.VerifiedPaymentNotification;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantIds;
import io.saasforge.security.TraceContext;
import io.saasforge.security.crypto.EncryptedCredential;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Function;

import static io.saasforge.app.credential.payment.JdbcWechatPaymentState.Coordinates;
import static io.saasforge.app.credential.payment.JdbcWechatPaymentState.Operation;
import static io.saasforge.app.credential.payment.JdbcWechatPaymentState.Outcome;
import static io.saasforge.app.credential.payment.JdbcWechatPaymentState.Owner;
import static io.saasforge.app.credential.payment.WechatMerchantTarget.Use.WECHAT_CALLBACK_DECRYPT;
import static io.saasforge.app.credential.payment.WechatMerchantTarget.Use.WECHAT_CALLBACK_OVERLAP;
import static io.saasforge.app.credential.payment.WechatMerchantTarget.Use.WECHAT_REQUEST_SIGN;

final class WechatManagedPaymentChannel implements PaymentChannelPort, ScopedCredentialConsumerPort {
    private static final CredentialScope GLOBAL = CredentialScope.global();
    private static final String START_INTENT_TYPE = "WECHAT_JSAPI_PREPAY_INTENT";
    private static final String LAUNCH_TYPE = "WECHAT_JSAPI_PREPAY_LAUNCH";
    private static final Duration BUDGET = Duration.ofSeconds(30);

    @FunctionalInterface
    interface GatewayFactory {
        WechatJsapiGateway open(WechatMerchantTarget target, Config signing, Runnable confirmDispatch);
    }

    private record OutboundProof(Owner owner, Operation operation, WechatMerchantTarget target, String reference,
            AtomicReference<Long> effectId) implements CredentialExecution.AppProof { }

    private record CallbackProof(WechatMerchantTarget target, WechatMerchantTarget.Use use,
            String reference) implements CredentialExecution.PlatformProof { }

    private record LaunchReceipt(String payerReference, String description, WechatJsapiLaunchParams launch) {
        @Override public String toString() { return "LaunchReceipt[redacted]"; }
    }

    private final JdbcWechatPaymentState state;
    private final CredentialBindingRepository bindings;
    private final ObjectProvider<CredentialAccessService> access;
    private final CurrentCredentialUser users;
    private final AppContextResolver apps;
    private final IamTenantService tenants;
    private final GatewayFactory gateways;
    private final Clock clock;
    private final CredentialCipherPort cipher;
    private final CredentialUnitOfWork transactions;
    private final ObjectMapper json;

    WechatManagedPaymentChannel(JdbcWechatPaymentState state, CredentialBindingRepository bindings,
            ObjectProvider<CredentialAccessService> access, CurrentCredentialUser users, AppContextResolver apps,
            IamTenantService tenants, GatewayFactory gateways, Clock clock, CredentialCipherPort cipher,
            CredentialUnitOfWork transactions, ObjectMapper json) {
        this.state = state;
        this.bindings = bindings;
        this.access = access;
        this.users = users;
        this.apps = apps;
        this.tenants = tenants;
        this.gateways = gateways;
        this.clock = clock;
        this.cipher = cipher;
        this.transactions = transactions;
        this.json = json;
    }

    @Override
    public PaymentChannel channel() {
        return PaymentChannel.WECHAT_JSAPI;
    }

    @Override
    public String consumerType() {
        return WechatMerchantTarget.CONSUMER;
    }

    @Override
    public boolean resumesOriginalStart() {
        return true;
    }

    @Override
    public void reserveStart(PaymentChannelStartRequest request, boolean newAttempt) {
        var key = startKey(request);
        requireOperation(state.owner(key, true), Operation.PREPAY);
        var prior = state.reservedStart(key);
        if (prior.isPresent()) {
            requireReservedStart(request, prior.orElseThrow());
            return;
        }
        if (!newAttempt || state.existingPrepay(key) || state.pin(key).isPresent()) {
            throw PaymentException.providerResultUnknown();
        }
        byte[] fingerprint = startFingerprint(request);
        try {
            var sealed = cipher.encrypt(new CredentialScope(key.appId(), key.tenantId()), key.attemptId(), 1,
                    START_INTENT_TYPE, CredentialPurpose.SHORT_LIVED_RESULT, fingerprint);
            if (!state.reserveStart(key, sealed)) throw PaymentException.providerResultUnknown();
        } finally {
            Arrays.fill(fingerprint, (byte) 0);
        }
    }

    @Override
    public boolean mayFailStart(PaymentChannelStartRequest request) {
        var key = startKey(request);
        state.owner(key, true);
        return !state.existingPrepay(key) && state.pin(key).isEmpty();
    }

    @Override
    public PaymentChannelStartResult start(PaymentChannelStartRequest request) {
        requireReservedStart(request, state.reservedStart(startKey(request)).orElseThrow(PaymentException::providerResultUnknown));
        return outbound(startKey(request), Operation.PREPAY, adapter -> adapter.start(request),
                (proof, result) -> confirmLaunch(proof, request, (WechatJsapiLaunchParams) result.launch()));
    }

    @Override
    public PaymentChannelStartResult recoverStart(PaymentChannelStartRequest request) {
        var key = startKey(request);
        var owner = state.owner(key, false);
        if (owner.paymentStatus() != PaymentStatus.PENDING || !activeWechatAttempt(owner.attemptStatus())) {
            throw PaymentException.providerResultUnknown();
        }
        var prior = state.effect(key, Operation.PREPAY);
        if (prior.isEmpty() && owner.attemptStatus() == PaymentAttemptStatus.INITIATING
                && clock.instant().isBefore(owner.paymentDeadline()) && state.pin(key).isEmpty()) {
            return start(request);
        }
        var effect = prior.filter(value -> value.launch() != null && clock.instant().isBefore(value.launchExpiresAt()))
                .orElseThrow(PaymentException::providerResultUnknown);
        byte[] plaintext;
        try {
            plaintext = cipher.decrypt(new CredentialScope(key.appId(), key.tenantId()), effect.id(), 1, LAUNCH_TYPE,
                    CredentialPurpose.SHORT_LIVED_RESULT, effect.launch());
        } catch (RuntimeException unavailable) {
            throw PaymentException.providerResultUnknown();
        }
        try {
            var receipt = json.readValue(plaintext, LaunchReceipt.class);
            if (!Objects.equals(receipt.payerReference(), request.payerReference())
                    || !receipt.description().equals(request.description())) throw PaymentException.providerResultUnknown();
            return new PaymentChannelStartResult(PaymentAttemptStatus.AWAITING_PAYMENT, receipt.launch());
        } catch (RuntimeException invalid) {
            throw PaymentException.providerResultUnknown();
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    private void requireReservedStart(PaymentChannelStartRequest request, EncryptedCredential sealed) {
        var key = startKey(request);
        byte[] original;
        try {
            original = cipher.decrypt(new CredentialScope(key.appId(), key.tenantId()), key.attemptId(), 1,
                    START_INTENT_TYPE, CredentialPurpose.SHORT_LIVED_RESULT, sealed);
        } catch (RuntimeException denied) {
            throw PaymentException.providerResultUnknown();
        }
        byte[] supplied = startFingerprint(request);
        try {
            if (!MessageDigest.isEqual(original, supplied)) throw PaymentException.providerResultUnknown();
        } finally {
            Arrays.fill(original, (byte) 0);
            Arrays.fill(supplied, (byte) 0);
        }
    }

    private static byte[] startFingerprint(PaymentChannelStartRequest request) {
        return Sha256Digests.framed(request.paymentId().toString(), request.merchantTradeNo(), request.amount().toPlainString(),
                request.currency(), request.description(), request.expiresAt().toString(),
                Objects.toString(request.payerReference(), "")).getBytes(StandardCharsets.US_ASCII);
    }

    private static Coordinates startKey(PaymentChannelStartRequest request) {
        return new Coordinates(request.tenantId(), request.sourceAppId(), request.paymentId(),
                request.attemptId(), request.merchantTradeNo());
    }

    @Override
    public PaymentTransactionSnapshot query(PaymentChannelQuery request) {
        var key = new Coordinates(request.tenantId(), request.sourceAppId(), request.paymentId(),
                request.attemptId(), request.merchantTradeNo());
        var result = outbound(key, Operation.QUERY, adapter -> adapter.query(request));
        if ((result.succeeded() || result.closed()) && key.tradeNo().equals(result.merchantTradeNo())) {
            requireAmount(state.owner(key, false), result.amount(), result.currency());
            settleTerminalTrade(key, result.closed() ? Outcome.CONFIRMED : Outcome.NOT_CLOSABLE);
        }
        return result;
    }

    @Override
    public void close(PaymentChannelCloseRequest request) {
        var key = new Coordinates(request.tenantId(), request.sourceAppId(), request.paymentId(),
                request.attemptId(), request.merchantTradeNo());
        requireOperation(state.owner(key, false), Operation.CLOSE);
        var prior = state.effect(key, Operation.CLOSE);
        if (prior.isPresent()) {
            var outcome = prior.orElseThrow().outcome();
            if (outcome == Outcome.CONFIRMED) return;
            if (outcome == Outcome.NOT_CLOSABLE) throw PaymentException.notPending();
            throw PaymentException.providerResultUnknown();
        }
        outbound(key, Operation.CLOSE, adapter -> {
            adapter.close(request);
            return null;
        }, (proof, result) -> {
            if (proof.effectId().get() == null) throw PaymentException.providerResultUnknown();
            settleTerminalTrade(key, Outcome.CONFIRMED);
        });
    }

    @Override
    public VerifiedPaymentNotification verifyAndParse(PaymentNotificationRequest request) {
        String serial = request.headers().get("Wechatpay-Serial");
        if (serial == null || serial.length() > 128 || !serial.matches("[A-Za-z0-9_-]+")) {
            throw PaymentException.notificationInvalid();
        }
        var ingress = state.callbackFor(serial, clock.instant(), false);
        var target = ingress.target();
        Instant deadline = clock.instant().plus(BUDGET);
        if (ingress.cutoff() != null) deadline = earlier(deadline, ingress.cutoff());
        var current = callbackDecryptor(target, WECHAT_CALLBACK_DECRYPT, deadline);
        Instant overlapUntil = target.aesOverlapUntil();
        var overlap = overlapUntil == null ? null : callbackDecryptor(target, WECHAT_CALLBACK_OVERLAP, earlier(overlapUntil, deadline));
        var verified = WechatPaySdkCryptography.verifyNotification(
                target.notificationTrust(), request, current, overlap, overlapUntil, clock);
        var key = state.verifiedTrade(verified.merchantTradeNo()).orElseThrow(PaymentException::notificationInvalid);
        var pin = state.pin(key).orElseThrow(PaymentException::notificationInvalid);
        if (!target.sameMerchant(state.target(pin.targetId(), false))) throw PaymentException.notificationInvalid();
        requireAmount(state.owner(key, false), verified.amount(), verified.currency());
        settleTerminalTrade(key, Outcome.NOT_CLOSABLE);
        return verified;
    }

    private <T> T outbound(Coordinates key, Operation operation, Function<WechatJsapiPaymentChannelAdapter, T> invoke) {
        return outbound(key, operation, invoke, (proof, result) -> finish(proof, Outcome.CONFIRMED));
    }

    private <T> T outbound(Coordinates key, Operation operation, Function<WechatJsapiPaymentChannelAdapter, T> invoke,
            BiConsumer<OutboundProof, T> complete) {
        var owner = state.owner(key, false);
        requireOperation(owner, operation);
        if (operation == Operation.PREPAY && state.existingPrepay(key)) throw PaymentException.providerResultUnknown();
        var pin = operation == Operation.PREPAY ? null : state.pin(key).orElseThrow(PaymentException::channelUnavailable);
        var target = pin == null ? state.selectedFor(owner, false) : state.target(pin.targetId(), false);
        var binding = binding(target, WECHAT_REQUEST_SIGN);
        requirePin(pin, target, binding);

        var reference = "wechat-payment:" + key.paymentId() + ":attempt:" + key.attemptId() + ":" + operation;
        var proof = new OutboundProof(owner, operation, target, reference, new AtomicReference<>());
        var security = SecurityContext.systemExecution(tenants.requireActiveTenantContext(key.tenantId()),
                apps.requireAppContext(key.appId()), TraceContext.currentTraceId(), reference);
        var deadline = clock.instant().plus(BUDGET);
        if (operation == Operation.PREPAY) deadline = earlier(deadline, owner.paymentDeadline());
        var use = context(target, binding, WECHAT_REQUEST_SIGN, deadline, new CredentialExecution.App(security, reference, proof));
        try (var lease = access.getObject().openMaterial(use, binding.id())) {
            if (!(lease.material() instanceof CredentialMaterial.SigningKey material)
                    || material.algorithm() != CredentialMaterial.SigningAlgorithm.RSA_PKCS8) throw denied();
            var signing = WechatPaySdkCryptography.merchantSigning(target.merchantId(), target.merchantSerial(),
                    RsaPrivateKeyOperations.decodePkcs8(material.key()), target.providerSerial(), target.publicKey());
            var gateway = gateways.open(target, signing, lease.permit()::consume);
            var adapter = new WechatJsapiPaymentChannelAdapter(gateway, target.providerAppId(), target.merchantId(),
                    target.notifyUrl().toASCIIString());
            T result = invoke.apply(adapter);
            complete.accept(proof, result);
            return result;
        } catch (RuntimeException failed) {
            if (proof.effectId().get() != null && state.effect(key, operation)
                    .filter(effect -> effect.id().equals(proof.effectId().get())).isPresent()) {
                finish(proof, Outcome.UNKNOWN);
                throw PaymentException.providerResultUnknown();
            }
            if (operation == Operation.PREPAY && state.existingPrepay(key)) throw PaymentException.providerResultUnknown();
            throw PaymentException.channelUnavailable();
        }
    }

    private WechatPaySdkCryptography.CallbackDecryption callbackDecryptor(WechatMerchantTarget target,
            WechatMerchantTarget.Use use, Instant deadline) {
        // The SDK only invokes this closure after successful verification of the exact raw notification.
        return (associatedData, nonce, ciphertext) -> {
            var binding = binding(target, use);
            String reference = "wechat-callback:" + target.id() + ":use:" + MybatisPlusIdGenerator.nextId();
            var proof = new CallbackProof(target, use, reference);
            var execution = new CredentialExecution.Platform(TenantIds.DEFAULT_PLATFORM_TENANT_ID, reference, proof);
            try (var lease = access.getObject().openMaterial(context(target, binding, use, deadline, execution), binding.id())) {
                if (!(lease.material() instanceof CredentialMaterial.Aes256GcmKey material)) throw denied();
                byte[] key = Base64.getDecoder().decode(material.keyBase64());
                try {
                    lease.permit().consume();
                    return WechatPaySdkCryptography.decryptAes(key, associatedData, nonce, ciphertext);
                } finally {
                    Arrays.fill(key, (byte) 0);
                }
            }
        };
    }

    @Override
    public CredentialConsumerPolicy lockForBinding(SecurityContext supplied, BindCredentialCommand command) {
        users.requireRecord(supplied, GLOBAL, "read");
        var target = state.target(command.consumer().id(), true);
        var use = purpose(command.purpose());
        var policy = target.policy(use);
        if (!GLOBAL.equals(command.scope()) || !GLOBAL.equals(command.consumerScope())
                || !target.consumer().equals(command.consumer()) || use.scheme() != command.scheme()
                || command.fixedMaterialVersion() == null || !policy.equals(command.consumerPolicy())
                || use == WECHAT_CALLBACK_OVERLAP && target.aesOverlapUntil() == null) throw denied();
        return policy;
    }

    @Override
    public void lockForUnbinding(SecurityContext supplied, CredentialBinding binding) {
        users.requireRecord(supplied, GLOBAL, "read");
        var target = state.target(binding.consumer().id(), true);
        requireBinding(target, binding, purpose(binding.purpose()));
        if (state.bindingStillNeeded(binding)) throw denied();
    }

    @Override
    public CredentialConsumerPolicy lockForAppUse(CredentialUseContext use, CredentialBinding binding,
            CredentialExecution.App execution) {
        return lockForAppAdmission(use, binding, execution).policy();
    }

    @Override
    public AppAdmission lockForAppAdmission(CredentialUseContext use, CredentialBinding binding, CredentialExecution.App execution) {
        if (!(execution.proof() instanceof OutboundProof proof)
                || execution.securityContext().authMethod() != AuthenticationMethod.SYSTEM_EXECUTION
                || !proof.reference().equals(execution.reference())) throw denied();
        var key = proof.owner().coordinates();
        if (!key.appId().equals(execution.sourceAppId()) || !key.tenantId().equals(execution.tenantId())) throw denied();
        state.lockActiveAppScope(key);
        var live = state.owner(key, true);
        requireOperation(live, proof.operation());
        if (!proof.owner().equals(live)) throw denied();
        var pin = proof.operation() == Operation.PREPAY ? null : state.pin(key).orElseThrow(WechatManagedPaymentChannel::denied);
        var target = pin == null ? state.selectedFor(live, true) : state.target(pin.targetId(), true);
        if (!proof.target().equals(target)) throw denied();
        requirePin(pin, target, binding);
        requireBinding(target, binding, WECHAT_REQUEST_SIGN);
        Instant deadline = proof.operation() == Operation.PREPAY
                ? earlier(use.deadline(), live.paymentDeadline()) : use.deadline();
        return new AppAdmission(target.policy(WECHAT_REQUEST_SIGN), deadline);
    }

    @Override
    public void confirmAppDispatch(CredentialUseContext use, CredentialBinding binding, CredentialExecution.App execution) {
        if (!(execution.proof() instanceof OutboundProof proof)) throw denied();
        if (proof.operation() != Operation.QUERY) {
            proof.effectId().set(state.admit(proof.owner().coordinates(), proof.operation(), proof.target(), binding, clock.instant()));
        }
    }

    @Override
    public CredentialConsumerPolicy lockForPlatformUse(CredentialUseContext use, CredentialBinding binding,
            CredentialExecution.Platform execution) {
        if (!(execution.proof() instanceof CallbackProof proof)
                || !TenantIds.DEFAULT_PLATFORM_TENANT_ID.equals(execution.tenantId())
                || !proof.reference().equals(execution.reference())) throw denied();
        state.lockPlatformTenant(execution.tenantId());
        var ingress = state.callbackFor(proof.target().providerSerial(), clock.instant(), true);
        var target = ingress.target();
        Instant now = clock.instant();
        if (!proof.target().equals(target) || ingress.cutoff() != null
                && (!ingress.cutoff().isAfter(now) || use.deadline().isAfter(ingress.cutoff()))) throw denied();
        if (proof.use() == WECHAT_CALLBACK_OVERLAP
                && (target.aesOverlapUntil() == null || !target.aesOverlapUntil().isAfter(now)
                || use.deadline().isAfter(target.aesOverlapUntil()))) throw denied();
        requireBinding(target, binding, proof.use());
        return target.policy(proof.use());
    }

    private CredentialBinding binding(WechatMerchantTarget target, WechatMerchantTarget.Use use) {
        var binding = bindings.findActiveConsumer(GLOBAL, target.consumer(), use.name()).orElseThrow(WechatManagedPaymentChannel::denied);
        requireBinding(target, binding, use);
        return binding;
    }

    private static CredentialUseContext context(WechatMerchantTarget target, CredentialBinding binding, WechatMerchantTarget.Use use,
            Instant deadline, CredentialExecution execution) {
        return new CredentialUseContext(GLOBAL, GLOBAL, target.consumer(), use.name(),
                target.policy(use), deadline, execution, binding.bindingGeneration());
    }

    private static void requireBinding(WechatMerchantTarget target, CredentialBinding binding, WechatMerchantTarget.Use use) {
        if (!GLOBAL.equals(binding.scope()) || !GLOBAL.equals(binding.consumerScope()) || !target.consumer().equals(binding.consumer())
                || !use.name().equals(binding.purpose()) || use.scheme() != binding.scheme() || binding.fixedMaterialVersion() == null
                || !target.policy(use).equals(binding.consumerPolicy())) throw denied();
    }

    private static void requirePin(JdbcWechatPaymentState.Pin pin, WechatMerchantTarget target, CredentialBinding binding) {
        if (pin != null && (!pin.targetId().equals(target.id()) || !pin.bindingId().equals(binding.id())
                || pin.bindingGeneration() != binding.bindingGeneration())) throw denied();
    }

    private static void requireOperation(Owner owner, Operation operation) {
        var status = owner.attemptStatus();
        boolean active = activeWechatAttempt(status);
        boolean allowed = switch (operation) {
            case PREPAY -> owner.paymentStatus() == PaymentStatus.PENDING && status == PaymentAttemptStatus.INITIATING;
            case QUERY -> active || status == PaymentAttemptStatus.SUCCEEDED;
            case CLOSE -> owner.paymentStatus() == PaymentStatus.PENDING && active;
        };
        if (!allowed) throw denied();
    }

    private static boolean activeWechatAttempt(PaymentAttemptStatus status) {
        return status == PaymentAttemptStatus.INITIATING || status == PaymentAttemptStatus.AWAITING_PAYMENT;
    }

    private static WechatMerchantTarget.Use purpose(String code) {
        try {
            return WechatMerchantTarget.Use.valueOf(code);
        } catch (IllegalArgumentException invalid) {
            throw denied();
        }
    }

    private void confirmLaunch(OutboundProof proof, PaymentChannelStartRequest request, WechatJsapiLaunchParams launch) {
        var key = proof.owner().coordinates();
        Long effectId = Objects.requireNonNull(proof.effectId().get());
        byte[] plaintext = json.writeValueAsBytes(new LaunchReceipt(request.payerReference(), request.description(), launch));
        try {
            transactions.required(() -> {
                var encrypted = cipher.encrypt(new CredentialScope(key.appId(), key.tenantId()), effectId, 1,
                        LAUNCH_TYPE, CredentialPurpose.SHORT_LIVED_RESULT, plaintext);
                if (!state.confirmLaunch(key, effectId, encrypted, proof.owner().paymentDeadline(), clock.instant())) {
                    throw PaymentException.providerResultUnknown();
                }
                return null;
            });
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    private void finish(OutboundProof proof, Outcome outcome) {
        Long effectId = proof.effectId().get();
        if (effectId != null) state.finish(proof.owner().coordinates(), effectId, outcome, clock.instant());
    }

    private void settleTerminalTrade(Coordinates key, Outcome closeOutcome) {
        transactions.required(() -> {
            state.owner(key, true);
            state.settleTerminalTrade(key, closeOutcome, clock.instant());
            return null;
        });
    }

    private static void requireAmount(Owner owner, BigDecimal amount, String currency) {
        if (owner.amount().compareTo(amount) != 0 || !Objects.equals(owner.currency(), currency)) {
            throw PaymentException.notificationAmountMismatch();
        }
    }

    private static Instant earlier(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }

    private static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "WECHAT_PAYMENT_CREDENTIAL_DENIED");
    }
}
