package com.loop.interview.quickbite;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import static com.loop.interview.quickbite.RefundPolicy.Kind;
import static com.loop.interview.quickbite.RefundResult.*;

@Service
public class AgentTools {
    public record Result(String tool, String status, Object data) {
        Result(String tool, String status) { this(tool, status, Map.of()); }
    }
    record Proposal(UUID proposalId, String orderId, Kind kind, Integer lineId,
                    String label, Long amountPaise, String reason) {}
    record Item(int lineId, String name, long pricePaise) {}

    private final JdbcTemplate jdbc;
    private final RefundService refunds;
    private final Clock clock;

    private final Operations operations;

    AgentTools(JdbcTemplate jdbc, RefundService refunds, Clock clock, Operations operations) {
        this.operations = operations;
        this.jdbc = jdbc;
        this.refunds = refunds;
        this.clock = clock;
    }

    private boolean fields(JsonNode args, String... keys) {
        return args != null && args.isObject() && args.size() == keys.length
            && Arrays.stream(keys).allMatch(args::has);
    }

    private boolean validOrder(JsonNode args) {
        String id = args.path("order_id").textValue();
        return id != null && id.matches("[A-Za-z0-9_-]{1,64}");
    }

    Result dispatch(String customer, String message, String tool, JsonNode args) {
        var invalid = new Result(tool, "INVALID_ARGUMENTS");
        return switch (tool) {
            case "list_orders" -> {
                if (!fields(args)) yield invalid;
                var orders = jdbc.queryForList("""
                    SELECT id AS "orderId", status, delivered_at AS "deliveredAt"
                    FROM orders WHERE customer_id = ? ORDER BY promised_at DESC LIMIT 10
                    """, customer);
                yield new Result(tool, "OK", Map.of("orders", orders));
            }
            case "get_orders" -> {
                if (!fields(args, "order_id") || !validOrder(args)) yield invalid;
                String id = args.get("order_id").textValue();
                var order = jdbc.queryForList("""
                    SELECT id AS "orderId", status, delivered_at AS "deliveredAt",
                           promised_at AS "promisedAt", delivery_fee_paise AS "deliveryFeePaise"
                    FROM orders WHERE customer_id = ? AND id = ?
                    """, customer, id);
                if (order.isEmpty()) yield new Result(tool, "ORDER_UNAVAILABLE");
                order.getFirst().put("items", items(customer, id));
                yield new Result(tool, "OK", order.getFirst());
            }
            case "request_refund" -> {
                if (!fields(args, "order_id", "kind", "line_id") || !validOrder(args)
                    || !args.get("kind").isTextual()) yield invalid;
                Kind kind;
                try { kind = Kind.valueOf(args.get("kind").textValue()); }
                catch (IllegalArgumentException e) { yield invalid; }
                var line = args.get("line_id");
                if (kind == Kind.LATE ? !line.isNull() :
                    !line.isIntegralNumber() || !line.canConvertToInt() || line.intValue() < 1) yield invalid;
                String id = args.get("order_id").textValue();
                Integer lineId = line.isNull() ? null : line.intValue();
                var fees = jdbc.queryForList("SELECT delivery_fee_paise FROM orders WHERE customer_id = ? AND id = ?",
                    Long.class, customer, id);
                if (fees.isEmpty()) yield new Result(tool, "ORDER_UNAVAILABLE");
                var lines = items(customer, id);
                if (!ClaimMatch.matches(message, id, kind, lineId, lines))
                    yield new Result(tool, "TARGET_MISMATCH", Map.of("orderId", id,
                        "purchasedItems", lines.stream().map(Item::name).toList()));
                Item target = kind == Kind.LATE ? new Item(0, "Delivery fee", fees.getFirst())
                    : lines.stream().filter(i -> lineId.equals(i.lineId())).findFirst().orElseThrow();
                yield new Result(tool, "AWAITING_CONFIRMATION", new Proposal(UUID.randomUUID(), id, kind,
                    lineId, target.name(), target.pricePaise(), null));
            }
            case "escalation_to_human" -> {
                if (!fields(args, "reason")) yield invalid;
                String reason = args.get("reason").textValue();
                if (reason == null || reason.isBlank() || reason.length() > 300 || reason.contains("\0")) yield invalid;
                yield new Result(tool, "AWAITING_CONFIRMATION",
                    new Proposal(UUID.randomUUID(), null, null, null, null, null, reason.strip()));
            }
            default -> new Result("unknown", "UNKNOWN_TOOL");
        };
    }

    private List<Item> items(String customer, String id) {
        return jdbc.query("""
                    SELECT i.line_id, i.name, i.price_paise FROM order_items i
                    JOIN orders o ON o.id = i.order_id WHERE o.customer_id = ? AND o.id = ?
                    ORDER BY i.line_id
                    """, (rs, n) -> new Item(rs.getInt(1), rs.getString(2), rs.getLong(3)), customer, id);
    }

    // Reachable only from the confirmation endpoint. No model-supplied decisions or amounts.
    Result confirm(String customer, Proposal p) {
        if (p.reason() != null) {
            jdbc.update("INSERT INTO human_cases (customer_id, reason, created_at) VALUES (?, ?, ?)",
                customer, p.reason(), clock.instant().atOffset(ZoneOffset.UTC));
            operations.afterCommit(() -> operations.event("escalations"));
            return new Result("escalation_to_human", "ESCALATED", Map.of("reason", p.reason()));
        }
        var data = new LinkedHashMap<String,Object>();
        data.put("orderId", p.orderId());
        data.put("label", p.label());
        var result = refunds.requestRefund(customer, p.orderId(), p.kind(), p.lineId());
        String status = switch (result) {
            case REFUNDED r -> {
                data.put("amountPaise", r.amountPaise());
                yield "REFUNDED";
            }
            case ESCALATED e -> {
                data.put("amountPaise", e.amountPaise());
                data.put("reason", e.reason());
                yield "ESCALATED";
            }
            case REJECTED r -> {
                data.put("reason", r.reason());
                yield "REJECTED";
            }
        };
        return new Result("request_refund", status, data);
    }
}
