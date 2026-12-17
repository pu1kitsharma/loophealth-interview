import { useQuery } from "@tanstack/react-query";
import { http } from "./api";

type Metrics = {
  refunds: number; "refund.rupees": number; escalations: number;
  rejections: Record<string, number>; errors: number; duplicates: number;
  "budget.stops": number; "llm.tokens": number; "llm.rupees": number;
  "llm.calls": number; "llm.meanMs": number; "llm.timeouts": number; "llm.failures": number;
};

export function MetricsPanel() {
  const metrics = useQuery({
    queryKey: ["metrics"], queryFn: () => http.get<Metrics>("/demo/metrics"), refetchInterval: 5000
  });
  if (!metrics.data) return <p className="muted">{metrics.isError ? "Metrics unavailable" : "Loading metrics…"}</p>;
  return <MetricsView data={metrics.data} stale={metrics.isError} />;
}

export function MetricsView({data: m, stale}: {data: Metrics; stale: boolean}) {
  const rows = [
    ["Budget stops", m["budget.stops"]], ["Timeouts", m["llm.timeouts"]], ["Duplicate IDs", m.duplicates],
    ["Model calls", m["llm.calls"]], ["Failures", m["llm.failures"]], ["Mean latency", Math.round(m["llm.meanMs"]) + " ms"],
    ["Token estimate", m["llm.tokens"]], ["Cost estimate", "₹" + m["llm.rupees"].toFixed(4)], ["Errors", m.errors],
    ["Refunds", m.refunds], ["Paid", "₹" + m["refund.rupees"].toFixed(2)], ["Escalations", m.escalations]
  ];
  return <section aria-label="Operations metrics" className="metrics">
    <h2>Since startup {stale && <small> · Updates paused</small>}</h2>
    <dl>{rows.map(([label, value]) => <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}</dl>
    {Object.entries(m.rejections).map(([reason, count]) =>
      <p className="muted" key={reason}>Rejected · {reason.replaceAll("_", " ").toLowerCase()} · {count}</p>)}
  </section>;
}
