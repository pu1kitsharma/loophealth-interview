package com.loop.interview.quickbite;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import org.slf4j.MDC;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.WebUtils;
import static com.loop.interview.quickbite.ChatService.*;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api")
class ChatController {
    private final ChatService agent;
    private final JdbcTemplate jdbc;

    private final Operations operations;

    ChatController(ChatService agent, JdbcTemplate jdbc, Operations operations) {
        this.operations = operations;
        this.agent = agent;
        this.jdbc = jdbc;
    }

    record Selection(String customerId) {}
    record Message(UUID conversationId, String message, @JsonProperty("request_id") UUID requestId) {}
    record Decision(UUID conversationId, UUID proposalId, @JsonProperty("request_id") UUID requestId) {}

    @GetMapping("/demo/customers")
    List<Map<String,Object>> customers() {
        return jdbc.queryForList("SELECT id, name FROM customers ORDER BY id");
    }

    @PostMapping("/demo/session")
    Map<String,Object> select(@RequestBody Selection request, HttpSession session) {
        String id = request.customerId();
        if (id == null || id.isBlank() || id.length() > 64 || id.contains("\0"))
            throw new ResponseStatusException(BAD_REQUEST, "Invalid customer");
        if (jdbc.queryForList("SELECT id FROM customers WHERE id = ?", id).isEmpty())
            throw new ResponseStatusException(NOT_FOUND, "Unknown customer");
        synchronized (WebUtils.getSessionMutex(session)) {
            var last = (Conversation) session.getAttribute("conversation");
            var conversation = new Conversation(id, last == null ? new ModelBudget.Session() : last.usage);
            session.setAttribute("conversation", conversation);
            return Map.of("conversationId", conversation.id, "customerId", id);
        }
    }

    private Conversation active(HttpSession session, UUID id) {
        var conversation = (Conversation) session.getAttribute("conversation");
        if (conversation == null) throw new ResponseStatusException(UNAUTHORIZED, "Select a customer");
        if (!conversation.id.equals(id)) throw new ResponseStatusException(CONFLICT, "Conversation changed");
        return conversation;
    }

    @PostMapping("/chat")
    Reply chat(@RequestBody Message request, HttpSession session) {
        String message = request.message();
        if (message == null || message.isBlank() || message.length() > 2000)
            throw new ResponseStatusException(BAD_REQUEST, "Message must contain 1 to 2000 characters");
        synchronized (WebUtils.getSessionMutex(session)) {
            var conversation = active(session, request.conversationId());
            return once(conversation, request.requestId(), "message:" + message, () -> agent.chat(conversation, message));
        }
    }

    @PostMapping("/chat/confirm")
    Reply confirm(@RequestBody Decision request, HttpSession session) {
        return resolve(request, session, true);
    }

    @PostMapping("/chat/dismiss")
    Reply dismiss(@RequestBody Decision request, HttpSession session) {
        return resolve(request, session, false);
    }

    private Reply resolve(Decision request, HttpSession session, boolean confirm) {
        synchronized (WebUtils.getSessionMutex(session)) {
            var conversation = active(session, request.conversationId());
            return once(conversation, request.requestId(), confirm + ":" + request.proposalId(), () -> {
                if (conversation.pending == null || !conversation.pending.proposalId().equals(request.proposalId()))
                    throw new ResponseStatusException(CONFLICT, "Proposal expired");
                return agent.resolve(conversation, confirm);
            });
        }
    }

    // Serialized by the same session mutex as customer switching. Never re-run a cached write.
    private Reply once(Conversation conversation, UUID key, String payload, Supplier<Reply> action) {
        if (key == null) return action.get();
        MDC.put("request_id", key.toString());
        String fingerprint = fingerprint(payload);
        var cached = conversation.replies.get(key);
        if (cached != null) {
            operations.event("duplicates");
            if (!cached.fingerprint().equals(fingerprint))
                throw new ResponseStatusException(CONFLICT, "Request ID already used");
            return cached.reply();
        }
        if (conversation.attempted.contains(key)) {
            operations.event("duplicates");
            throw new ResponseStatusException(CONFLICT, "Request already processed");
        }
        long before = conversation.usage.tokens;
        Reply reply = action.get();
        if (conversation.usage.tokens > before) conversation.attempted.add(key);
        if (conversation.replies.size() >= 64) conversation.replies.pollFirstEntry();
        conversation.replies.put(key, new Cached(fingerprint, reply));
        return reply;
    }

    private String fingerprint(String payload) {
        try {
            var sha = java.security.MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha.digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // Local interviewer view. Deliberately absent from the model's tool set.
    @GetMapping("/demo/activity")
    List<Map<String,Object>> activity() {
        return jdbc.queryForList("""
            SELECT c.name, a.order_id AS "orderId", coalesce(i.name, 'Delivery fee') AS label,
                   a.outcome, a.amount_paise AS "amountPaise", coalesce(a.review_reason, a.kind) AS reason,
                   a.created_at AS "createdAt", a.id AS sequence
            FROM claims a JOIN customers c ON c.id = a.customer_id
            LEFT JOIN order_items i ON i.order_id = a.order_id AND i.line_id = a.line_id
            UNION ALL
            SELECT c.name, NULL, 'Human support', 'ESCALATED', NULL, h.reason, h.created_at, h.id
            FROM human_cases h JOIN customers c ON c.id = h.customer_id
            ORDER BY "createdAt" DESC, sequence DESC
            """);
    }
}
