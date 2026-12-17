package com.loop.interview.quickbite;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;
import static java.util.concurrent.TimeUnit.*;
import static com.loop.interview.quickbite.LLMClient.*;

@Component
class ModelBudget {
    private static final Logger log = LoggerFactory.getLogger(ModelBudget.class);

    static final class Session {
        final ArrayDeque<Long> messages = new ArrayDeque<>();
        long tokens;
    }

    static final class Stop extends Exception {
        final String code;
        Stop(String code) { this.code = code; }
    }

    private final Safety limits;
    private final LLMClient model;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final MeterRegistry metrics;

    ModelBudget(Safety limits, LLMClient model, JdbcTemplate jdbc, ObjectMapper json, MeterRegistry metrics) {
        this.limits = limits;
        this.model = model;
        this.jdbc = jdbc;
        this.json = json;
        this.metrics = metrics;
    }

    // Session access is serialized by the HTTP session mutex, including retries.
    final class TurnBudget {
        private final Session session;
        private final long deadline = System.nanoTime() + MILLISECONDS.toNanos(limits.deadlineMs());
        private int attempts;
        private int output = limits.outputTokens();

        TurnBudget(Session session) throws Stop {
            this.session = session;
            long start = System.nanoTime();
            while (!session.messages.isEmpty() && start - session.messages.peek() >= MINUTES.toNanos(1))
                session.messages.remove();
            if (session.messages.size() >= limits.messagesPerMinute()) throw new Stop("MESSAGE_LIMIT");
            session.messages.add(start);
        }

        Step next(ChatService.Conversation conversation, String message, List<AgentTools.Result> results)
                throws Stop {
            for (int retry = 0; ; retry++) {
                if (attempts >= limits.maxCalls()) throw new Stop("TOOL_LIMIT");
                if (output <= 0) throw new Stop("OUTPUT_LIMIT");
                int cap = Math.min(output, limits.callOutputTokens());
                var prompt = new Prompt(List.copyOf(conversation.history), message, List.copyOf(results), cap);
                long backoff = retry == 0 ? 0 : MILLISECONDS.toNanos(100L << (retry - 1));
                if (deadline - System.nanoTime() <= backoff) throw new Stop("DEADLINE");
                try {
                    NANOSECONDS.sleep(backoff);
                    reserve(session, prompt);
                    output -= cap;
                    attempts++;
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) throw new Stop("DEADLINE");
                    long timeout = Math.min(remaining, MILLISECONDS.toNanos(limits.callTimeoutMs()));
                    var task = new FutureTask<>(() -> model.next(prompt));
                    long start = System.nanoTime();
                    Thread.startVirtualThread(task);
                    try {
                        return task.get(timeout, NANOSECONDS);
                    } catch (TimeoutException e) {
                        log.warn("Model call timed out after {} ms", NANOSECONDS.toMillis(timeout));
                        metrics.counter("quickbite.llm.failures", "reason", "timeout").increment();
                        throw new Stop(timeout == remaining ? "DEADLINE" : "MODEL_TIMEOUT");
                    } catch (ExecutionException e) {
                        boolean clientError = e.getCause() instanceof RestClientResponseException http
                            && http.getStatusCode().is4xxClientError();
                        log.warn("Model call failed (attempt {}): {}", retry + 1, e.getCause().getClass().getSimpleName());
                        metrics.counter("quickbite.llm.failures", "reason", clientError ? "4xx" : "provider").increment();
                        if (!clientError || retry == 2) throw new Stop("MODEL_UNAVAILABLE");
                    } finally {
                        task.cancel(true);
                        metrics.timer("quickbite.llm.latency").record(System.nanoTime() - start, NANOSECONDS);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new Stop("MODEL_UNAVAILABLE");
                }
            }
        }
    }

    private void reserve(Session session, Prompt prompt) throws Stop {
        // On-device inference has no usage receipts. Charge the whole allocation, even on failure.
        long tokens;
        try {
            tokens = 600L + (json.writeValueAsBytes(prompt).length + 2L) / 3 + prompt.maxOutputTokens();
        } catch (IOException e) {
            throw new Stop("MODEL_UNAVAILABLE");
        }
        if (tokens > limits.sessionTokens() - session.tokens) throw new Stop("SESSION_LIMIT");
        BigDecimal cost = limits.rupeesPer1k().multiply(BigDecimal.valueOf(tokens, 3));
        if (limits.dailyRupees().signum() == 0 || cost.compareTo(limits.dailyRupees()) > 0)
            throw new Stop("DAILY_LIMIT");
        if (cost.signum() > 0 && jdbc.update("""
            INSERT INTO llm_daily_spend(day, rupees) VALUES ((CURRENT_TIMESTAMP AT TIME ZONE 'UTC')::date, ?)
            ON CONFLICT (day) DO UPDATE SET rupees = llm_daily_spend.rupees + excluded.rupees
            WHERE llm_daily_spend.rupees + excluded.rupees <= ?
            """, cost, limits.dailyRupees()) == 0) throw new Stop("DAILY_LIMIT");
        session.tokens += tokens;
        metrics.counter("quickbite.llm.tokens").increment(tokens);
        metrics.counter("quickbite.llm.rupees").increment(cost.doubleValue());
    }

}
