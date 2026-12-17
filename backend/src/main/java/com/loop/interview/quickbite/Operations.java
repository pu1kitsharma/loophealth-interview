package com.loop.interview.quickbite;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import org.slf4j.*;
import org.springframework.transaction.support.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;
import static com.loop.interview.quickbite.RefundResult.*;

@RestController
class Operations extends OncePerRequestFilter {
    private static final Logger LOG = LoggerFactory.getLogger(Operations.class);
    private final MeterRegistry meters;

    Operations(MeterRegistry meters) { this.meters = meters; }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String trace = UUID.randomUUID().toString();
        MDC.put("trace_id", trace);
        MDC.put("request_id", UUID.randomUUID().toString());
        response.setHeader("X-Trace-Id", trace);
        boolean failed = true;
        try {
            chain.doFilter(request, response);
            failed = false;
        } finally {
            int status = failed ? 500 : response.getStatus();
            if (status >= 400) meters.counter("quickbite.errors").increment();
            if ("POST".equals(request.getMethod()) || status >= 400)
                LOG.atInfo().addKeyValue("http_status", status).log("request completed");
            MDC.remove("trace_id");
            MDC.remove("request_id");
        }
    }

    void event(String name) { meters.counter("quickbite." + name).increment(); }

    void decision(RefundResult result) {
        if (result instanceof REJECTED r) {
            meters.counter("quickbite.rejections", "reason", r.reason().name()).increment();
            return;
        }
        afterCommit(() -> {
            if (result instanceof REFUNDED r) {
                event("refunds");
                meters.counter("quickbite.refund.rupees").increment(r.amountPaise() / 100.0);
            } else event("escalations");
        });
    }

    void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) action.run();
        else TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { action.run(); }
        });
    }

    private double total(String name) {
        return meters.find("quickbite." + name).counters().stream()
            .mapToDouble(io.micrometer.core.instrument.Counter::count).sum();
    }

    @GetMapping("/api/demo/metrics")
    Map<String,Object> snapshot() {
        var latency = meters.timer("quickbite.llm.latency");
        var timeouts = meters.counter("quickbite.llm.failures", "reason", "timeout");
        var rejected = new TreeMap<String,Double>();
        meters.find("quickbite.rejections").counters().forEach(c ->
            rejected.put(c.getId().getTag("reason"), c.count()));
        var panel = new TreeMap<String,Object>();
        for (String name : List.of("refunds", "refund.rupees", "escalations", "errors", "duplicates",
                "budget.stops", "llm.tokens", "llm.rupees", "llm.failures"))
            panel.put(name, total(name));
        panel.put("llm.calls", latency.count());
        panel.put("llm.meanMs", latency.mean(java.util.concurrent.TimeUnit.MILLISECONDS));
        panel.put("llm.timeouts", timeouts.count());
        panel.put("rejections", rejected);
        return panel;
    }
}
