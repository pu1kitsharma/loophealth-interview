import { test } from "node:test";
import assert from "node:assert/strict";
import { createServer } from "vite";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";

test("panel separates exhausted budgets, model timeouts and duplicate requests", async () => {
  const vite = await createServer({server: {middlewareMode: true, hmr: false, ws: false}, optimizeDeps: {noDiscovery: true}});
  try {
    const {MetricsView} = await vite.ssrLoadModule("/src/MetricsPanel.tsx");
    const data = {
      "budget.stops": 2, "llm.timeouts": 3, duplicates: 5, "llm.calls": 7,
      "llm.failures": 4, "llm.meanMs": 85, "llm.tokens": 1500, "llm.rupees": 0.01,
      refunds: 1, "refund.rupees": 180, escalations: 1, errors: 0, rejections: {NOT_LATE: 1}
    };
    const html = renderToStaticMarkup(createElement(MetricsView, {data, stale: true}));
    for (const [name, value] of [["Budget stops",2], ["Timeouts",3], ["Duplicate IDs",5], ["Paid","₹180.00"]])
      assert.ok(html.includes(`<dt>${name}</dt><dd>${value}</dd>`));
    assert.match(html, /not late/);
    assert.match(html, /Updates paused/);
  } finally { await vite.close(); }
});
