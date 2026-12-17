package com.loop.interview.quickbite;

import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import static com.loop.interview.quickbite.AgentTools.*;
import static com.loop.interview.quickbite.LLMClient.*;

@Service
class ChatService {
    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    record Cached(String fingerprint, Reply reply) {}
    record Reply(String modelText, List<Result> toolResults) {}

    static final class Conversation {
        final UUID id = UUID.randomUUID();
        final String customer;
        final Deque<Turn> history = new ArrayDeque<>();
        final LinkedHashMap<UUID, Cached> replies = new LinkedHashMap<>();
        // Retain IDs for model attempts even after their response bodies age out.
        // The session token cap bounds the number of admitted attempts.
        final Set<UUID> attempted = new HashSet<>();
        final ModelBudget.Session usage;
        Proposal pending;

        Conversation(String customer) { this(customer, new ModelBudget.Session()); }
        Conversation(String customer, ModelBudget.Session usage) {
            this.customer = customer;
            this.usage = usage;
        }

        void remember(String message, String text, String outcome) {
            if (history.size() == 4) history.removeFirst();
            history.addLast(new Turn(shorten(message), shorten(text), outcome));
        }

        private String shorten(String text) {
            return text.substring(0, Math.min(240, text.length()));
        }
    }

    private final ModelBudget budget;
    private final Operations operations;
    private final AgentTools tools;

    ChatService(ModelBudget budget, AgentTools tools, Operations operations) {
        this.operations = operations;
        this.budget = budget;
        this.tools = tools;
    }

    Reply chat(Conversation conversation, String message) {
        conversation.pending = null;
        var results = new ArrayList<Result>();
        String text = "";
        try {
            var turn = budget.new TurnBudget(conversation.usage);
            while (true) {
                Step step = turn.next(conversation, message, results);
                if (step == null || step.text() == null || step.tool() == null || step.text().length() > 2000) {
                    results.add(new Result("agent", "INVALID_ARGUMENTS"));
                    break;
                }
                text = step.text();
                if (step.tool().equals("answer")) {
                    if (step.args() == null || !step.args().isObject() || !step.args().isEmpty())
                        results.add(new Result("agent", "INVALID_ARGUMENTS"));
                    break;
                }
                Result result = tools.dispatch(conversation.customer, message, step.tool(), step.args());
                results.add(result);
                if (result.data() instanceof Proposal p) conversation.pending = p;
                if (!result.status().equals("OK")) break;
            }
        } catch (ModelBudget.Stop stop) {
            log.warn("Chat turn stopped: {}", stop.code);
            operations.event(stop.code.endsWith("_LIMIT") || stop.code.equals("DEADLINE") ? "budget.stops" : "errors");
            results.add(new Result("agent", stop.code));
            conversation.pending = new Proposal(UUID.randomUUID(), null, null, null, null, null,
                "Automated support unavailable. Request a human review.");
            results.add(new Result("escalation_to_human", "AWAITING_CONFIRMATION", conversation.pending));
        }
        if (results.stream().anyMatch(r -> r.status().equals("UNKNOWN_TOOL") || r.status().equals("INVALID_ARGUMENTS")))
            operations.event("errors");
        String status = results.isEmpty() ? "ANSWERED" : results.getLast().status();
        conversation.remember(message, text, status);
        return new Reply(text, results);
    }

    Reply resolve(Conversation conversation, boolean confirm) {
        var p = conversation.pending;
        Result result = confirm ? tools.confirm(conversation.customer, p) : new Result("agent", "DISMISSED");
        conversation.pending = null;
        conversation.remember(confirm ? "Confirmed" : "Dismissed", "", result.status());
        return new Reply("", List.of(result));
    }
}
