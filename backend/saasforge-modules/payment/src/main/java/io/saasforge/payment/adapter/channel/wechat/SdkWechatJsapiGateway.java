package io.saasforge.payment.adapter.channel.wechat;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.error.ErrorType;
import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.config.PaymentProperties;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.port.PaymentChannelCloseRequest;
import io.saasforge.payment.port.PaymentChannelQuery;
import io.saasforge.payment.port.PaymentNotificationRequest;
import io.saasforge.payment.port.PaymentTransactionSnapshot;
import io.saasforge.payment.port.VerifiedPaymentNotification;
import com.wechat.pay.java.core.Config;
import com.wechat.pay.java.core.RSAPublicKeyConfig;
import com.wechat.pay.java.core.auth.Validator;
import com.wechat.pay.java.core.exception.WechatPayException;
import com.wechat.pay.java.core.http.DefaultHttpClientBuilder;
import com.wechat.pay.java.core.http.HostName;
import com.wechat.pay.java.core.http.HttpHeaders;
import com.wechat.pay.java.core.http.HttpClient;
import com.wechat.pay.java.core.notification.Constant;
import com.wechat.pay.java.core.notification.NotificationParser;
import com.wechat.pay.java.core.notification.RequestParam;
import com.wechat.pay.java.service.payments.jsapi.JsapiService;
import com.wechat.pay.java.service.payments.jsapi.JsapiServiceExtension;
import com.wechat.pay.java.service.payments.jsapi.model.Amount;
import com.wechat.pay.java.service.payments.jsapi.model.CloseOrderRequest;
import com.wechat.pay.java.service.payments.jsapi.model.Payer;
import com.wechat.pay.java.service.payments.jsapi.model.PrepayWithRequestPaymentResponse;
import com.wechat.pay.java.service.payments.jsapi.model.QueryOrderByOutTradeNoRequest;
import com.wechat.pay.java.service.payments.model.Transaction;
import com.wechat.pay.java.service.payments.model.TransactionAmount;
import okhttp3.OkHttpClient;
import okhttp3.Response;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.Proxy;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

public class SdkWechatJsapiGateway implements WechatJsapiGateway {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final OkHttpClient MANAGED_TRANSPORT = new OkHttpClient();
    private static final List<String> RESPONSE_SIGNATURE_HEADERS =
            List.of("Wechatpay-Serial", "Wechatpay-Timestamp", "Wechatpay-Nonce", "Wechatpay-Signature");

    private final String merchantId;
    private final String expectedAppId;
    private final String closedQueryAppId;
    private final JsapiServiceExtension paymentService;
    private final JsapiService queryService;
    private final NotificationParser notificationParser;

    public SdkWechatJsapiGateway(PaymentProperties.Wechat properties) {
        Objects.requireNonNull(properties, "properties must not be null");
        merchantId = requireText(properties.getMerchantId(), "merchantId must not be blank");
        expectedAppId = null;
        closedQueryAppId = properties.getAppId();
        RSAPublicKeyConfig config = new RSAPublicKeyConfig.Builder()
                .merchantId(properties.getMerchantId())
                .privateKeyFromPath(properties.getMerchantPrivateKeyPath())
                .merchantSerialNumber(properties.getMerchantCertificateSerialNo())
                .apiV3Key(properties.getApiV3Key())
                .publicKeyId(properties.getWechatPublicKeyId())
                .publicKeyFromPath(properties.getWechatPublicKeyPath())
                .build();
        HttpClient httpClient = new DefaultHttpClientBuilder()
                .config(config)
                .connectTimeoutMs(toMilliseconds(properties.getConnectTimeout().toMillis()))
                .readTimeoutMs(toMilliseconds(properties.getReadTimeout().toMillis()))
                .writeTimeoutMs(toMilliseconds(properties.getWriteTimeout().toMillis()))
                .enableRetryMultiDomain()
                .build();
        paymentService = new JsapiServiceExtension.Builder()
                .config(config)
                .httpClient(httpClient)
                .signType("RSA")
                .build();
        queryService = new JsapiService.Builder()
                .httpClient(httpClient)
                .build();
        notificationParser = new NotificationParser(config);
    }

    SdkWechatJsapiGateway(PaymentProperties.Wechat properties, ResolvedWechatPayCredentials credentials) {
        this(properties, credentials, () -> { }, new OkHttpClient(), HostName.API);
    }

    SdkWechatJsapiGateway(PaymentProperties.Wechat properties, ResolvedWechatPayCredentials credentials,
            WechatLegacyCredentialGate gate) {
        this(properties, credentials, gate, new OkHttpClient(), HostName.API);
    }

    SdkWechatJsapiGateway(PaymentProperties.Wechat properties, ResolvedWechatPayCredentials credentials,
            WechatLegacyCredentialGate gate, OkHttpClient transport, HostName host) {
        Objects.requireNonNull(properties, "properties must not be null");
        Objects.requireNonNull(credentials, "credentials must not be null");
        merchantId = requireText(properties.getMerchantId(), "merchantId must not be blank");
        expectedAppId = null;
        closedQueryAppId = properties.getAppId();
        RSAPublicKeyConfig config = new RSAPublicKeyConfig.Builder()
                .merchantId(properties.getMerchantId())
                .privateKey(credentials.merchantPrivateKeyPem())
                .merchantSerialNumber(properties.getMerchantCertificateSerialNo())
                .apiV3Key(properties.getApiV3Key())
                .publicKeyId(properties.getWechatPublicKeyId())
                .publicKey(credentials.wechatPublicKeyPem())
                .build();
        HttpClient httpClient = new DefaultHttpClientBuilder()
                .config(config)
                .okHttpClient(transport.newBuilder().addNetworkInterceptor(chain -> {
                    try (var lease = gate.acquireDispatch()) {
                        return chain.proceed(chain.request());
                    }
                }).build())
                .connectTimeoutMs(toMilliseconds(properties.getConnectTimeout().toMillis()))
                .readTimeoutMs(toMilliseconds(properties.getReadTimeout().toMillis()))
                .writeTimeoutMs(toMilliseconds(properties.getWriteTimeout().toMillis()))
                .enableRetryMultiDomain()
                .build();
        paymentService = new JsapiServiceExtension.Builder()
                .config(config)
                .hostName(host)
                .httpClient(httpClient)
                .signType("RSA")
                .build();
        queryService = new JsapiService.Builder()
                .hostName(host)
                .httpClient(httpClient)
                .build();
        notificationParser = new NotificationParser(config);
    }

    SdkWechatJsapiGateway(
            String merchantId,
            JsapiServiceExtension paymentService,
            JsapiService queryService,
            NotificationParser notificationParser
    ) {
        this(merchantId, null, paymentService, queryService, Objects.requireNonNull(notificationParser));
    }

    private SdkWechatJsapiGateway(
            String merchantId,
            String expectedAppId,
            JsapiServiceExtension paymentService,
            JsapiService queryService,
            NotificationParser notificationParser
    ) {
        this.merchantId = requireText(merchantId, "merchantId must not be blank");
        this.expectedAppId = expectedAppId;
        this.closedQueryAppId = expectedAppId;
        this.paymentService = Objects.requireNonNull(paymentService, "paymentService must not be null");
        this.queryService = Objects.requireNonNull(queryService, "queryService must not be null");
        this.notificationParser = notificationParser;
    }

    public static SdkWechatJsapiGateway managedOutbound(String merchantId, String appId, HostName host, Config signing,
            Duration connectTimeout, Duration readTimeout, Duration writeTimeout, Runnable confirmDispatch) {
        return managedOutbound(merchantId, appId, host, signing, connectTimeout, readTimeout, writeTimeout,
                MANAGED_TRANSPORT, confirmDispatch);
    }

    static SdkWechatJsapiGateway managedOutbound(String merchantId, String appId, HostName host, Config signing,
            Duration connectTimeout, Duration readTimeout, Duration writeTimeout, OkHttpClient transport,
            Runnable confirmDispatch) {
        Objects.requireNonNull(host, "registered host required");
        Objects.requireNonNull(confirmDispatch, "dispatch confirmation required");
        requireText(appId, "registered AppID required");
        var bounded = transport.newBuilder()
                .proxy(Proxy.NO_PROXY)
                .followRedirects(false)
                .followSslRedirects(false)
                .addInterceptor(chain -> {
                    var request = chain.request();
                    if (!request.url().isHttps() || !host.getValue().equals(request.url().host())) {
                        throw new IOException("Unexpected WeChat Pay destination");
                    }
                    var tagged = request.newBuilder().tag(DispatchAttempt.class, new DispatchAttempt()).build();
                    return normalizeSignatureHeaders(chain.proceed(tagged));
                })
                .addNetworkInterceptor(chain -> {
                    var request = chain.request();
                    var dispatch = request.tag(DispatchAttempt.class);
                    if (dispatch == null || !dispatch.sent().compareAndSet(false, true)) {
                        throw new IOException("WeChat Pay request already dispatched");
                    }
                    // The SDK has built the signed request, but the last interceptor has not sent it.
                    confirmDispatch.run();
                    return chain.proceed(request);
                })
                .build();
        HttpClient client = new DefaultHttpClientBuilder()
                .config(signing)
                .validator(managedValidator(signing.createValidator()))
                .okHttpClient(bounded)
                .connectTimeoutMs(toMilliseconds(connectTimeout.toMillis()))
                .readTimeoutMs(toMilliseconds(readTimeout.toMillis()))
                .writeTimeoutMs(toMilliseconds(writeTimeout.toMillis()))
                .build();
        var prepay = new JsapiServiceExtension.Builder()
                .config(signing).hostName(host).httpClient(client).signType("RSA").build();
        var queryAndClose = new JsapiService.Builder().hostName(host).httpClient(client).build();
        return new SdkWechatJsapiGateway(merchantId, appId, prepay, queryAndClose, null);
    }

    private static Response normalizeSignatureHeaders(Response response) throws IOException {
        if (!response.isSuccessful()) return response;
        // The SDK looks up these HTTP fields by exact spelling, including for HTTP/2 responses.
        var normalized = response.newBuilder();
        for (String name : RESPONSE_SIGNATURE_HEADERS) {
            List<String> values = response.headers(name);
            if (values.size() != 1) {
                response.close();
                throw new IOException("Invalid WeChat Pay response signature headers");
            }
            normalized.header(name, values.getFirst());
        }
        return normalized.build();
    }

    private static Validator managedValidator(Validator sdkValidator) {
        return new Validator() {
            @Override
            public <T> boolean validate(HttpHeaders headers, String body) {
                try {
                    return sdkValidator.validate(headers, body);
                } catch (IllegalArgumentException invalidResponse) {
                    return false;
                }
            }

            @Override
            public <T> String getSerialNumber() {
                return sdkValidator.getSerialNumber();
            }
        };
    }

    private record DispatchAttempt(AtomicBoolean sent) {
        private DispatchAttempt() {
            this(new AtomicBoolean());
        }
    }

    @Override
    public WechatJsapiLaunchParams prepay(PrepayRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        if (expectedAppId != null && (!merchantId.equals(request.merchantId()) || !expectedAppId.equals(request.appId()))) {
            throw channelServiceFailure();
        }
        try {
            PrepayWithRequestPaymentResponse response = paymentService.prepayWithRequestPayment(toSdkPrepayRequest(request));
            return new WechatJsapiLaunchParams(
                    response.getAppId(),
                    response.getTimeStamp(),
                    response.getNonceStr(),
                    response.getPackageVal(),
                    response.getSignType(),
                    response.getPaySign()
            );
        } catch (WechatPayException exception) {
            throw channelServiceFailure();
        }
    }

    @Override
    public PaymentTransactionSnapshot query(PaymentChannelQuery request) {
        Objects.requireNonNull(request, "request must not be null");
        try {
            QueryOrderByOutTradeNoRequest sdkRequest = new QueryOrderByOutTradeNoRequest();
            sdkRequest.setMchid(merchantId);
            sdkRequest.setOutTradeNo(request.merchantTradeNo());
            return toSnapshot(queryService.queryOrderByOutTradeNo(sdkRequest));
        } catch (WechatPayException exception) {
            throw channelServiceFailure();
        }
    }

    @Override
    public void close(PaymentChannelCloseRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        try {
            CloseOrderRequest sdkRequest = new CloseOrderRequest();
            sdkRequest.setMchid(merchantId);
            sdkRequest.setOutTradeNo(request.merchantTradeNo());
            queryService.closeOrder(sdkRequest);
        } catch (WechatPayException exception) {
            throw channelServiceFailure();
        }
    }

    @Override
    public VerifiedPaymentNotification verifyAndParse(PaymentNotificationRequest request) {
        if (notificationParser == null) {
            throw PaymentException.notificationInvalid();
        }
        return verifyNotification(notificationParser, request, merchantId, null);
    }

    static VerifiedPaymentNotification verifyNotification(NotificationParser parser, PaymentNotificationRequest request,
            String merchantId, String expectedAppId) {
        Objects.requireNonNull(request, "request must not be null");
        try {
            Transaction transaction = parser.parse(toRequestParam(request), Transaction.class);
            if (!merchantId.equals(transaction.getMchid())
                    || expectedAppId != null && !expectedAppId.equals(transaction.getAppid())
                    || transaction.getTradeState() != Transaction.TradeStateEnum.SUCCESS) {
                throw PaymentException.notificationInvalid();
            }
            TransactionAmount amount = Objects.requireNonNull(transaction.getAmount(), "transaction amount must not be null");
            return new VerifiedPaymentNotification(
                    PaymentChannel.WECHAT_JSAPI,
                    notificationEventId(request.rawBody()),
                    transaction.getOutTradeNo(),
                    transaction.getTransactionId(),
                    fromFen(amount.getTotal()),
                    amount.getCurrency()
            );
        } catch (PaymentException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw PaymentException.notificationInvalid();
        }
    }

    private PaymentTransactionSnapshot toSnapshot(Transaction transaction) {
        Objects.requireNonNull(transaction, "transaction must not be null");
        requireMerchant(transaction);
        TransactionAmount amount = Objects.requireNonNull(transaction.getAmount(), "transaction amount must not be null");
        return new PaymentTransactionSnapshot(
                PaymentChannel.WECHAT_JSAPI,
                transaction.getOutTradeNo(),
                transaction.getTransactionId(),
                fromFen(amount.getTotal()),
                amount.getCurrency(),
                transaction.getTradeState() == Transaction.TradeStateEnum.SUCCESS ? PaymentTransactionSnapshot.State.SUCCEEDED
                        : transaction.getTradeState() == Transaction.TradeStateEnum.CLOSED
                            && closedQueryAppId != null && closedQueryAppId.equals(transaction.getAppid()) ? PaymentTransactionSnapshot.State.CLOSED
                        : PaymentTransactionSnapshot.State.PENDING
        );
    }

    private void requireMerchant(Transaction transaction) {
        if (!merchantId.equals(transaction.getMchid())
                || expectedAppId != null && !expectedAppId.equals(transaction.getAppid())) {
            throw PaymentException.notificationInvalid();
        }
    }

    private static com.wechat.pay.java.service.payments.jsapi.model.PrepayRequest toSdkPrepayRequest(
            WechatJsapiGateway.PrepayRequest request
    ) {
        Amount amount = new Amount();
        amount.setTotal(toSdkFen(request.amountInFen()));
        amount.setCurrency(request.currency());
        Payer payer = new Payer();
        payer.setOpenid(request.payerOpenId());
        com.wechat.pay.java.service.payments.jsapi.model.PrepayRequest sdkRequest =
                new com.wechat.pay.java.service.payments.jsapi.model.PrepayRequest();
        sdkRequest.setAppid(request.appId());
        sdkRequest.setMchid(request.merchantId());
        sdkRequest.setDescription(request.description());
        sdkRequest.setOutTradeNo(request.merchantTradeNo());
        sdkRequest.setNotifyUrl(request.notifyUrl());
        sdkRequest.setTimeExpire(DateTimeFormatter.ISO_INSTANT.format(request.expiresAt()));
        sdkRequest.setAmount(amount);
        sdkRequest.setPayer(payer);
        return sdkRequest;
    }

    private static RequestParam toRequestParam(PaymentNotificationRequest request) {
        return new RequestParam.Builder()
                .serialNumber(request.headers().get("Wechatpay-Serial"))
                .nonce(request.headers().get("Wechatpay-Nonce"))
                .signature(request.headers().get("Wechatpay-Signature"))
                .timestamp(request.headers().get("Wechatpay-Timestamp"))
                .signType(Constant.RSA_SIGN_TYPE)
                .body(request.rawBody())
                .build();
    }

    private static String notificationEventId(String rawBody) {
        try {
            JsonNode id = OBJECT_MAPPER.readTree(rawBody).path("id");
            if (!id.isTextual() || id.asText().isBlank()) {
                throw PaymentException.notificationInvalid();
            }
            return id.asText();
        } catch (JacksonException exception) {
            throw PaymentException.notificationInvalid();
        }
    }

    private static int toSdkFen(long amountInFen) {
        try {
            return Math.toIntExact(amountInFen);
        } catch (ArithmeticException exception) {
            throw new PaymentException(ErrorType.BAD_REQUEST, "PAYMENT_AMOUNT_INVALID", "payment amount is invalid");
        }
    }

    private static BigDecimal fromFen(Integer amountInFen) {
        if (amountInFen == null || amountInFen <= 0) {
            throw PaymentException.notificationInvalid();
        }
        return BigDecimal.valueOf(amountInFen, 2);
    }

    private static int toMilliseconds(long timeoutInMilliseconds) {
        try {
            return Math.toIntExact(timeoutInMilliseconds);
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("payment wechat timeout is too large");
        }
    }

    private static PaymentException channelServiceFailure() {
        return new PaymentException(
                ErrorType.INTERNAL,
                "PAYMENT_CHANNEL_SERVICE_FAILURE",
                "payment channel service is unavailable"
        );
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value;
    }
}
