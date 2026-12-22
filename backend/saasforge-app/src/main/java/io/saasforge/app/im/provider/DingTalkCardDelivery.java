package io.saasforge.app.im.provider;

import io.saasforge.app.im.provider.DingTalkCardStore.Card;
import io.saasforge.app.im.provider.DingTalkCardStore.Claim;
import io.saasforge.app.im.provider.DingTalkCardStore.Route;
import io.saasforge.app.im.provider.DingTalkCardStore.State;
import io.saasforge.app.im.provider.card.DingTalkCardText;
import io.saasforge.app.im.provider.device.DingTalkCardProtocol;
import io.saasforge.app.im.provider.device.DingTalkCardProtocol.Operation;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.stream.ImEventService;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImMessageKind;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImAgentPort;
import io.saasforge.im.port.ImDeliveryPort.Delivery;
import io.saasforge.im.port.ImDeliveryPort.Outcome;
import io.saasforge.im.port.ImDeliveryPort.Result;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public final class DingTalkCardDelivery {
    private static final String PENDING = "IM_DINGTALK_CARD_PENDING";
    private static final String UNCONFIRMED = "IM_DINGTALK_CARD_RESPONSE_UNCONFIRMED";
    private static final String ROUTE_DENIED = "IM_DINGTALK_CARD_ROUTE_DENIED";
    private static final String WORKER_DENIED = "IM_DINGTALK_CARD_NOT_ADMITTED";
    private static final String INITIAL = "处理中…";
    private static final String PAUSED = "当前会话已暂停，等待继续。";
    private static final Set<String> RUN_IN_PROGRESS = Set.of("QUEUED", "RUNNING", "WAITING_APPROVAL");
    private static final Set<String> RUN_TERMINAL = Set.of("SUCCEEDED", "FAILED", "CANCELLED", "EXPIRED");
    private static final Duration TIMEOUT = Duration.ofSeconds(12);

    private final DingTalkCardStore cards;
    private final ImProviderStore providers;
    private final ImProviderAdapter.Transport transport;
    private final ImApplicationPolicy policy;
    private final ImIdentityPort identities;
    private final Supplier<ImEventService> streams;
    private final Supplier<ImAgentPort> agents;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final ImProviderJobScheduler jobs;

    DingTalkCardDelivery(DingTalkCardStore cards, ImProviderStore providers, ImProviderAdapter.Transport transport,
            ImApplicationPolicy policy, ImIdentityPort identities, Supplier<ImEventService> streams, Supplier<ImAgentPort> agents,
            TransactionOperations transactions, Clock clock, ImProviderJobScheduler jobs) {
        this.cards = cards;
        this.providers = providers;
        this.transport = transport;
        this.policy = policy;
        this.identities = identities;
        this.streams = streams;
        this.agents = agents;
        this.transactions = transactions;
        this.clock = clock;
        this.jobs = jobs;
    }

    private record Plan(Operation operation, String projection, String text, boolean failed) {
        @Override public String toString() { return "DingTalkCardPlan[operation=" + operation + "]"; }
    }

    /** Only a definitely unused card route returns null to the original delivery's text adapter. */
    public Result deliver(Delivery delivery) {
        if (delivery.channel().type() != ImChannelType.PROVIDER || delivery.claim() == null) { return null; }
        Card card = cards.card(delivery);
        if (card != null && terminal(card)) { return result(card); }
        Route route = cards.route(delivery, clock.instant());
        if (route == null || !DingTalkCardProtocol.validTemplate(route.template())) {
            return card == null ? null : result(Outcome.UNKNOWN, card, ROUTE_DENIED);
        }
        cards.recover(route.scope(), route.dispatch(), clock.instant());
        card = cards.card(route);
        if (card != null && terminal(card)) { return result(card); }
        if (card != null && !card.sameConnection(route)) { return result(Outcome.UNKNOWN, card, ROUTE_DENIED); }
        if ((card == null || card.state() == State.NEW && card.attempt() == null)
                && jobs.cancellationRequested(ImProviderJobScheduler.Kind.IM_DINGTALK_CARD, route.scope(), route.dispatch())) {
            return null;
        }

        boolean textOnly = delivery.content().parts().stream()
                .allMatch(part -> part.kind() == ImMessageKind.TEXT || part.kind() == ImMessageKind.CITATION);
        if (!textOnly) {
            return card == null ? null : result(Outcome.REJECTED, card, "IM_DINGTALK_CARD_OUTPUT_UNSUPPORTED");
        }
        String text = DingTalkCardText.render(delivery.content().parts().stream()
                .filter(part -> part.kind() == ImMessageKind.TEXT).map(part -> part.text()).collect(Collectors.joining("\n")));
        if (text.isBlank()) { text = "已完成，本轮没有文本答复。"; }
        Plan finalPlan = new Plan(Operation.FINAL, "FINAL", text, false);
        try {
            if (card == null || card.state() == State.NEW) {
                process(route, card, new Plan(Operation.CREATE, null, INITIAL, false), delivery, () -> true);
                card = cards.card(delivery);
            }
            if (card != null && card.state() == State.ACTIVE) {
                process(route, card, finalPlan, delivery, () -> true);
                card = cards.card(delivery);
            }
            return card == null ? result(Outcome.RETRYABLE, null, PENDING) : result(card);
        } catch (ImException denied) {
            if ("IM_DINGTALK_CARD_PREFLIGHT_UNAVAILABLE".equals(denied.code())) {
                return result(Outcome.RETRYABLE, card, denied.code());
            }
            return result(Outcome.REJECTED, card, "IM_DINGTALK_CARD_AUTHORIZATION_DENIED");
        } catch (io.saasforge.agent.application.runtime.AgentRuntimePolicyException denied) {
            return result(Outcome.REJECTED, card, "IM_DINGTALK_CARD_AUTHORIZATION_DENIED");
        }
    }

    Instant advance(ImScope scope, Long dispatch, Duration interval, BooleanSupplier executionCurrent) {
        Instant now = clock.instant();
        cards.recover(scope, dispatch, now);
        var route = cards.route(scope, dispatch);
        Card card = cards.card(scope, dispatch);
        if (card != null && terminal(card)) { return null; }
        if (card != null && card.leaseUntil() != null && card.leaseUntil().isAfter(now)) { return card.leaseUntil(); }
        if (route == null || !DingTalkCardProtocol.validTemplate(route.template())
                || card != null && !card.sameConnection(route)) { return null; }
        boolean activeCard = card != null && card.state() == State.ACTIVE;
        boolean creating = !activeCard && RUN_IN_PROGRESS.contains(route.runStatus());
        boolean ongoing = route.currentDispatch() && (activeCard || creating);
        boolean finalizing = activeCard && route.complete() && !route.hasDelivery() && RUN_TERMINAL.contains(route.runStatus());
        if (!ongoing && !finalizing) { return null; }
        if (!"BOT".equals(route.mode())) { return now.plus(interval); }
        if (card != null && card.dueAt().isAfter(now)) { return card.dueAt(); }
        var context = current(route);
        var plan = projection(route, card, context);
        if (plan != null) {
            process(route, card, plan, null, executionCurrent);
            card = cards.card(route);
            if (card != null && terminal(card)) { return null; }
        }
        Instant next = clock.instant().plus(interval);
        return card != null && card.dueAt().isAfter(next) ? card.dueAt() : next;
    }

    private Plan projection(Route route, Card card, SecurityContext context) {
        if (!"BOT".equals(route.mode())) { return null; }
        if (card == null || card.state() == State.NEW) {
            return route.currentDispatch() && RUN_IN_PROGRESS.contains(route.runStatus())
                    ? new Plan(Operation.CREATE, null, INITIAL, false) : null;
        }
        if (route.complete() && !route.hasDelivery() && RUN_TERMINAL.contains(route.runStatus())) {
            return switch (route.runStatus()) {
                case "SUCCEEDED" -> new Plan(Operation.FINAL, "FINAL", "已完成，本轮没有文本答复。", false);
                case "CANCELLED" -> new Plan(Operation.FINAL, "FINAL", "本轮已取消。", true);
                default -> new Plan(Operation.FINAL, "FINAL", "本轮未能完成。", true);
            };
        }
        if (!route.currentDispatch()) { return null; }
        if ("WAITING_APPROVAL".equals(route.runStatus()) && !"PAUSED".equals(card.projection())) {
            return new Plan(Operation.UPDATE, "PAUSED", PAUSED, false);
        }
        if ("RUNNING".equals(route.runStatus()) || "SUCCEEDED".equals(route.runStatus())) {
            var preview = streams.get().latestText(context, route.conversation(), route.run(), 0);
            if (preview == null || Objects.equals(card.projection(), "TEXT:" + preview.cursor())) { return null; }
            String text = DingTalkCardText.render(preview.text());
            if (!text.isBlank()) { return new Plan(Operation.UPDATE, "TEXT:" + preview.cursor(), text, false); }
        }
        return null;
    }

    private void process(Route route, Card card, Plan plan, Delivery delivery, BooleanSupplier executionCurrent) {
        var context = current(route);
        if (delivery != null) { agents.get().authorizeResult(context, route.scope(), route.run()); }
        var key = new ImProviderStore.Key(route.scope(), route.channel());
        var connection = providers.find(key);
        if (connection == null || connection.secretGeneration() != route.secretGeneration()) { return; }
        ImProviderAdapter.Config config;
        try {
            config = providers.config(connection);
        } catch (ImException denied) {
            throw denied;
        } catch (RuntimeException unavailable) {
            throw new ImException("IM_DINGTALK_CARD_PREFLIGHT_UNAVAILABLE");
        }
        var address = providers.cardAddress(key, route.input());
        if (!sameAddress(route, address)) { return; }

        Claim claim = transactions.execute(tx -> {
            if (!cards.lockTarget(route) || !route.equals(fresh(route, delivery)) || !executionCurrent.getAsBoolean()) { return null; }
            return cards.reserve(route, cards.card(route), plan.operation(), plan.projection(), clock.instant(),
                    delivery == null ? null : delivery.claim().until());
        });
        if (claim == null) { return; }

        var exchange = new CardExchange(claim, card, plan, delivery, config, executionCurrent);
        ImProviderAdapter.SendResult outcome;
        try {
            var write = new DingTalkCardProtocol.Write(claim.track(), claim.attempt(), plan.operation(), plan.text(), plan.failed());
            outcome = DingTalkCardProtocol.send(config, address, write, exchange);
        } catch (RuntimeException unavailable) {
            outcome = exchange.started ? ImProviderAdapter.SendResult.unknown(UNCONFIRMED)
                    : ImProviderAdapter.SendResult.retryable(WORKER_DENIED);
        }
        var observed = outcome;
        transactions.executeWithoutResult(tx -> cards.finish(claim, observed, exchange.started, clock.instant()));
    }

    private Route fresh(Route route, Delivery delivery) {
        return delivery == null ? cards.route(route.scope(), route.dispatch()) : cards.route(delivery, clock.instant());
    }

    private SecurityContext current(Route route) {
        var identity = route.identity();
        var authorized = policy.currentForRead(identities.validate(identity));
        identity.matches(ImActor.from(authorized));
        return authorized;
    }

    private static boolean sameAddress(Route route, JsonNode address) {
        if (address == null || !address.isObject() || !address.path("recipient").isTextual()) { return false; }
        String kind = address.path("kind").asString();
        return route.group() == null ? "PRIVATE".equals(kind)
                : "GROUP".equals(kind) && route.group().equals(address.path("recipient").asString());
    }

    private final class CardExchange implements ImProviderAdapter.Transport {
        private final Claim claim;
        private final Card card;
        private final Plan plan;
        private final Delivery delivery;
        private final ImProviderAdapter.Config config;
        private final BooleanSupplier executionCurrent;
        private boolean started;

        private CardExchange(Claim claim, Card card, Plan plan, Delivery delivery, ImProviderAdapter.Config config,
                BooleanSupplier executionCurrent) {
            this.claim = claim;
            this.card = card;
            this.plan = plan;
            this.delivery = delivery;
            this.config = config;
            this.executionCurrent = executionCurrent;
        }

        @Override
        public void beforeDelivery() {
            config.requireCurrent();
            Route route = claim.route();
            var context = current(route);
            if (delivery != null) {
                agents.get().authorizeResult(context, route.scope(), route.run());
            } else if (!plan.equals(projection(route, card, context))) {
                throw new ImException(WORKER_DENIED);
            }
            if (started || !Boolean.TRUE.equals(transactions.execute(tx ->
                    cards.lockTarget(route) && route.equals(fresh(route, delivery)) && executionCurrent.getAsBoolean()
                            && cards.start(claim, clock.instant())))) {
                throw new ImException(WORKER_DENIED);
            }
            started = true;
        }

        @Override
        public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body)
                throws IOException, InterruptedException {
            if (!started) { config.requireCurrent(); }
            var remaining = Duration.between(clock.instant(), claim.until());
            if (remaining.isZero() || remaining.isNegative()) { throw new IOException(WORKER_DENIED); }
            return transport.exchange(method, uri, headers, body, remaining.compareTo(TIMEOUT) < 0 ? remaining : TIMEOUT);
        }
    }

    private static boolean terminal(Card card) {
        return card.state() != State.NEW && card.state() != State.ACTIVE;
    }

    private static Result result(Card card) {
        return switch (card.state()) {
            case FALLBACK -> null;
            case FINALIZED -> result(Outcome.ACCEPTED, card, null);
            case FAILED -> result(Outcome.REJECTED, card, card.resultCode());
            case UNKNOWN -> result(Outcome.UNKNOWN, card, card.resultCode());
            case NEW, ACTIVE -> result(Outcome.RETRYABLE, card, PENDING);
        };
    }

    private static Result result(Outcome outcome, Card card, String code) {
        String receipt = card == null || outcome == Outcome.RETRYABLE ? null : card.receipt();
        if (receipt != null && receipt.length() > 256) { receipt = "dingtalk-card:" + card.track(); }
        return new Result(outcome, receipt, code);
    }

}
