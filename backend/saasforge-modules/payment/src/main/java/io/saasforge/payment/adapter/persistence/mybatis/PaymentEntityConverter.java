package io.saasforge.payment.adapter.persistence.mybatis;

import io.saasforge.payment.domain.Payment;
import io.saasforge.payment.domain.PaymentAttempt;
import io.saasforge.payment.domain.PaymentAttemptStatus;
import io.saasforge.payment.domain.PaymentCallbackRecord;
import io.saasforge.payment.domain.PaymentCallbackRecordResult;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.domain.PaymentStatus;

import java.util.Objects;

public final class PaymentEntityConverter {

    public PaymentEntity toEntity(Payment payment) {
        Objects.requireNonNull(payment, "payment must not be null");
        PaymentEntity entity = new PaymentEntity();
        entity.id = payment.id();
        entity.paymentNo = payment.paymentNo();
        entity.tenantId = payment.tenantId();
        entity.sourceAppId = payment.sourceAppId();
        entity.bizType = payment.bizType();
        entity.bizId = payment.bizId();
        entity.amount = payment.amount();
        entity.currency = payment.currency();
        entity.status = payment.status().name();
        entity.expiresAt = payment.expiresAt();
        entity.idempotencyKey = payment.idempotencyKey();
        entity.succeededAt = payment.succeededAt();
        entity.versionNo = payment.versionNo();
        entity.createdAt = payment.createdAt();
        entity.updatedAt = payment.updatedAt();
        return entity;
    }

    public Payment toDomain(PaymentEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new Payment(
                entity.id,
                entity.paymentNo,
                entity.tenantId,
                entity.sourceAppId,
                entity.bizType,
                entity.bizId,
                entity.amount,
                entity.currency,
                PaymentStatus.valueOf(entity.status),
                entity.expiresAt,
                entity.idempotencyKey,
                entity.succeededAt,
                entity.versionNo,
                entity.createdAt,
                entity.updatedAt
        );
    }

    public PaymentAttemptEntity toEntity(PaymentAttempt attempt) {
        Objects.requireNonNull(attempt, "attempt must not be null");
        PaymentAttemptEntity entity = new PaymentAttemptEntity();
        entity.id = attempt.id();
        entity.tenantId = attempt.tenantId();
        entity.paymentId = attempt.paymentId();
        entity.channel = attempt.channel().name();
        entity.merchantProfileCode = attempt.merchantProfileCode();
        entity.merchantTradeNo = attempt.merchantTradeNo();
        entity.providerTransactionId = attempt.providerTransactionId();
        entity.status = attempt.status().name();
        entity.failureCode = attempt.failureCode();
        entity.succeededAt = attempt.succeededAt();
        entity.closedAt = attempt.closedAt();
        entity.versionNo = attempt.versionNo();
        entity.createdAt = attempt.createdAt();
        entity.updatedAt = attempt.updatedAt();
        return entity;
    }

    public PaymentAttempt toDomain(PaymentAttemptEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new PaymentAttempt(
                entity.id,
                entity.tenantId,
                entity.paymentId,
                PaymentChannel.valueOf(entity.channel),
                entity.merchantProfileCode,
                entity.merchantTradeNo,
                entity.providerTransactionId,
                PaymentAttemptStatus.valueOf(entity.status),
                entity.failureCode,
                entity.succeededAt,
                entity.closedAt,
                entity.versionNo,
                entity.createdAt,
                entity.updatedAt
        );
    }

    public PaymentCallbackRecordEntity toEntity(PaymentCallbackRecord callbackRecord) {
        Objects.requireNonNull(callbackRecord, "callbackRecord must not be null");
        PaymentCallbackRecordEntity entity = new PaymentCallbackRecordEntity();
        entity.id = callbackRecord.id();
        entity.tenantId = callbackRecord.tenantId();
        entity.paymentId = callbackRecord.paymentId();
        entity.attemptId = callbackRecord.attemptId();
        entity.channel = callbackRecord.channel().name();
        entity.providerEventId = callbackRecord.providerEventId();
        entity.payloadFingerprintSha256 = callbackRecord.payloadFingerprintSha256();
        entity.processingResult = callbackRecord.processingResult().name();
        entity.versionNo = callbackRecord.versionNo();
        entity.createdAt = callbackRecord.createdAt();
        entity.updatedAt = callbackRecord.updatedAt();
        return entity;
    }

    public PaymentCallbackRecord toDomain(PaymentCallbackRecordEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new PaymentCallbackRecord(
                entity.id,
                entity.tenantId,
                entity.paymentId,
                entity.attemptId,
                PaymentChannel.valueOf(entity.channel),
                entity.providerEventId,
                entity.payloadFingerprintSha256,
                PaymentCallbackRecordResult.valueOf(entity.processingResult),
                entity.versionNo,
                entity.createdAt,
                entity.updatedAt
        );
    }
}
