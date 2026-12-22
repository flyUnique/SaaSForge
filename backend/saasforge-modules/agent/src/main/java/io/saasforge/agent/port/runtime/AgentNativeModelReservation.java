package io.saasforge.agent.port.runtime;

public record AgentNativeModelReservation(
        String reservationKey, int maxOutputTokens, long maxOutputBytes, long timeoutMillis) {}
