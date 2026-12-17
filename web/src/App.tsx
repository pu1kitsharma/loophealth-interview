import { useEffect, useRef, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { MetricsPanel } from "./MetricsPanel";
import { http } from "./api";

type Customer = { id: string; name: string };
type Order = { orderId: string; status: string; deliveredAt: string | null };
type Result = { tool: string; status: string; data: Partial<Order> & {
  orders?: Order[]; items?: { lineId: number; name: string; pricePaise: number }[];
  kind?: string; label?: string; amountPaise?: number; reason?: string; proposalId?: string;
  deliveryFeePaise?: number; promisedAt?: string; purchasedItems?: string[];
} };
type Env = { modelText: string; toolResults: Result[] };
type Msg = { id: number; role: "user" | "bot"; text: string; results?: Result[] };
type Act = { name: string | null; orderId: string | null; label: string | null; outcome: string | null; amountPaise: number | null; reason: string | null; createdAt: string | null };

const inr = (p?: number | null) => (p == null ? "" : `₹${(p / 100).toFixed(2)}`);
const when = (s?: string | null) => (s ? new Date(s).toLocaleString("en-IN", { timeZone: "Asia/Kolkata", dateStyle: "medium", timeStyle: "short" }) : "—");
let seq = 0;

function ResultCard({ r, busy, done, onAct }: { r: Result; busy: boolean; done?: string; onAct: (a: "confirm" | "dismiss", id: string) => void }) {
  const d = r.data;
  let body: React.ReactNode;
  if (r.status === "AWAITING_CONFIRMATION" && d.proposalId) {
    body = (
      <>
        <p>{d.reason ? `Hand off to a human agent: ${d.reason}` : `Request a refund for ${d.label} · ${d.kind} · ${d.orderId} · `}<b>{inr(d.amountPaise)}</b></p>
        {done ? <span className="tag">{done}</span> : (
          <div className="row">
            <button disabled={busy} onClick={() => onAct("confirm", d.proposalId!)}>Confirm</button>
            <button className="ghost" disabled={busy} onClick={() => onAct("dismiss", d.proposalId!)}>Dismiss</button>
          </div>
        )}
      </>
    );
  } else if (r.status === "TARGET_MISMATCH") {
    body = <p>No refund started. I couldn’t match this request to one item or the delivery fee on {d.orderId}.
      {" "}This order contains {d.purchasedItems?.join(", ")}. Please name the exact item and what went wrong.</p>;
  } else if (r.status === "OK" && Array.isArray(d.orders)) {
    body = <ul>{d.orders.map((o) => <li key={o.orderId}><b>{o.orderId}</b> · {o.status} · {when(o.deliveredAt)}</li>)}</ul>;
  } else if (r.status === "OK" && d.orderId) {
    body = (
      <>
        <p><b>{d.orderId}</b> · {d.status} · promised {when(d.promisedAt)} · delivered {when(d.deliveredAt)}</p>
        <ul>{(d.items ?? []).map((i) => <li key={i.lineId}>{i.name} <span>{inr(i.pricePaise)}</span></li>)}</ul>
        <p className="muted">Delivery fee {inr(d.deliveryFeePaise)}</p>
      </>
    );
  } else {
    body = <p>{[d.orderId, d.label, inr(d.amountPaise), d.reason].filter(Boolean).join(" · ") || (r.status === "MODEL_UNAVAILABLE" ? "The assistant is unavailable. Please try again." : r.status === "ORDER_UNAVAILABLE" ? "I couldn’t find that order or item. Check the order number and try again." : r.status === "DISMISSED" ? "Request dismissed." : "No action taken.")}</p>;
  }
  return (
    <div className={`card s-${r.status}`}>
      <div className="card-h"><span>{r.tool.replaceAll("_", " ")}</span><span className="tag">{r.status.replace(/_/g, " ")}</span></div>
      {body}
    </div>
  );
}

export default function App() {
  const customers = useQuery({ queryKey: ["customers"], queryFn: () => http.get<Customer[]>("/demo/customers") });
  const [cust, setCust] = useState("");
  const [conv, setConv] = useState<string | null>(null);
  const [msgs, setMsgs] = useState<Msg[]>([]);
  const [input, setInput] = useState("");
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState("");
  const [retry, setRetry] = useState<(() => void) | null>(null);
  const [done, setDone] = useState<Record<string, string>>({});
  const activity = useQuery({ queryKey: ["activity"], queryFn: () => http.get<Act[]>("/demo/activity"), refetchInterval: 2000 });
  const acts = activity.data ?? [];
  const gen = useRef(0);
  const end = useRef<HTMLDivElement>(null);

  // Braces matter: newer Chromium returns a Promise from scrollIntoView, which React would treat as a cleanup fn.
  useEffect(() => {
    end.current?.scrollIntoView({ behavior: "smooth" });
  }, [msgs]);

  async function pick(id: string) {
    const g = ++gen.current;
    setRetry(null); setInput(""); setCust(id); setConv(null); setMsgs([]); setDone({}); setErr(""); setBusy(false);
    if (!id) return;
    setBusy(true);
    try {
      const s = await http.post<{ conversationId: string }>("/demo/session", { customerId: id });
      if (g === gen.current) setConv(s.conversationId);
    } catch { if (g === gen.current) setErr("Could not start session"); }
    finally { if (g === gen.current) setBusy(false); }
  }

  function push(env: Env) {
    const id = ++seq;
    setMsgs(m => [...m, { id, role: "bot", text: env.modelText ?? "", results: env.toolResults ?? [] }]);
  }

  async function run(fn: () => Promise<Env>) {
    const g = gen.current;
    setRetry(null); setBusy(true); setErr("");
    try { const env = await fn(); if (g === gen.current) push(env); }
    catch { if (g === gen.current) {
      setErr("Could not verify the response.");
      setRetry(() => () => run(fn));
    } }
    finally { if (g === gen.current) setBusy(false); }
  }

  function send(e: React.FormEvent) {
    e.preventDefault();
    const text = input.trim();
    if (!text || !conv || busy) return;
    setInput("");
    const id = ++seq;
    setMsgs(m => [...m, { id, role: "user", text }]);
    const request_id = crypto.randomUUID();
    run(() => http.post<Env>("/chat", { conversationId: conv, message: text, request_id }));
  }

  function act(a: "confirm" | "dismiss", proposalId: string) {
    if (!conv) return;
    const g = gen.current;
    const request_id = crypto.randomUUID();
    run(async () => {
      const reply = await http.post<Env>(`/chat/${a}`, { conversationId: conv, proposalId, request_id });
      if (g === gen.current) setDone(d => ({ ...d, [proposalId]: a === "confirm" ? "Submitted" : "Dismissed" }));
      void activity.refetch();
      return reply;
    });
  }

  return (
    <div className="app">
      <header>
        <h1>QuickBite <span>Support</span></h1>
        <select aria-label="Customer" disabled={busy} value={cust} onChange={e => pick(e.target.value)}>
          <option value="">Select a customer…</option>
          {customers.data?.map(c => <option key={c.id} value={c.id}>{c.name}</option>)}
        </select>
      </header>
      <main>
        <section className="chat">
          <div className="log">
            {!msgs.length && <div className="empty">
              <h2>{cust ? "How can we help?" : "Order support"}</h2>
              <p>{customers.isError ? "Could not load customers." : !cust ? "Choose a customer above to start." : "Ask about a delivery, a missing item or a refund."}</p>
              {conv && <div className="row">{["List my orders", "Talk to a human"].map(t =>
                <button className="ghost" key={t} onClick={() => setInput(t)}>{t}</button>)}</div>}
            </div>}
            {msgs.map(m => (
              <div key={m.id} className={`msg ${m.role}`}>
                {m.text && (m.results?.some(r => r.status !== "OK") ? (
                  <details className="bubble">
                    <summary>Unverified model text</summary>
                    <p>{m.text}</p>
                  </details>
                ) : (
                  <div className="bubble">
                    {m.role === "bot" && <small>Assistant · unverified</small>}
                    <p>{m.text}</p>
                  </div>
                ))}
                {m.results?.length ? (
                  <div className="results">
                    <small>Verified server results</small>
                    {m.results.map((r, i) => <ResultCard key={i} r={r} busy={busy} done={done[r.data.proposalId ?? ""] ?? (m !== msgs.at(-1) ? "Expired" : undefined)} onAct={act} />)}
                  </div>
                ) : null}
              </div>
            ))}
            {busy && <div className="typing"><i /><i /><i /></div>}
            <div ref={end} />
          </div>
          {err && <div className="err">{err} {retry && <button onClick={retry}>Retry</button>}</div>}
          <form onSubmit={send}>
            <input aria-label="Message" value={input} maxLength={2000} disabled={!conv || busy} placeholder={conv ? "Describe your issue…" : "Select a customer first"} onChange={e => setInput(e.target.value)} />
            <button disabled={!conv || busy || !input.trim()}>Send</button>
          </form>
        </section>
        <aside>
          <MetricsPanel />
          <h2>Operator activity {activity.isError ? " · Offline" : <span className="live">live</span>}</h2>
          <p className="summary">{inr(acts.reduce((n,a) => n + (a.outcome === "REFUNDED" ? a.amountPaise ?? 0 : 0),0))} refunded · {acts.filter(a => a.outcome === "ESCALATED").length} escalated</p>
          {acts.length === 0 && <p className="muted">No activity yet.</p>}
          {acts.map((a, i) => (
            <div key={i} className={`act s-${a.outcome ?? ""}`}>
              <div className="card-h"><b>{a.name ?? "Unknown"}</b><span className="tag">{a.outcome ?? "—"}</span></div>
              <p>{[a.orderId, a.label, a.amountPaise && a.outcome === "ESCALATED" ? inr(a.amountPaise) + " requested" : inr(a.amountPaise)].filter(Boolean).join(" · ")}</p>
              {a.reason && <p className="muted">{a.reason}</p>}
              <small>{when(a.createdAt)}</small>
            </div>
          ))}
        </aside>
      </main>
    </div>
  );
}
