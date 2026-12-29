"use strict";
// Dummy UI: talks to the real API through the gateway (same origin, proxied by nginx).

const $ = (s) => document.querySelector(s);
const esc = (v) => String(v ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const money = (n) => Number(n).toLocaleString(undefined, { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const FLOW = ["INITIATED", "AUTHORIZED", "CAPTURED", "REFUNDED", "SETTLED"];

const state = { token: null, user: null, payments: [], selected: null, lastReplay: null, timer: null };

function parseJwt(t) { return JSON.parse(atob(t.split(".")[1].replace(/-/g, "+").replace(/_/g, "/"))); }

function log(line, ok) {
  const li = document.createElement("li");
  li.className = ok ? "ok" : "err";
  li.textContent = `${new Date().toLocaleTimeString()} ${line}`;
  const ol = $("#log");
  ol.prepend(li);
  while (ol.children.length > 60) ol.lastChild.remove();
}

async function api(method, path, body, quiet) {
  const res = await fetch(path, {
    method,
    headers: { "Content-Type": "application/json", ...(state.token ? { Authorization: `Bearer ${state.token}` } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = text; }
  if (!quiet) log(`${method} ${path} → ${res.status}${res.ok ? "" : " " + (data?.code || "")}`, res.ok);
  if (!res.ok) { const e = new Error(data?.message || res.statusText); e.code = data?.code; e.status = res.status; throw e; }
  return data;
}

async function login(u, p) {
  const t = await api("POST", "/api/v1/auth/login", { username: u, password: p });
  state.token = t.accessToken;
  const c = parseJwt(t.accessToken);
  state.user = { name: u, role: c.roles, tenant: c.tenant_id, merchant: c.merchant_id };
  $("#who").textContent = `${u} · ${c.roles} · tenant ${c.tenant_id}${c.merchant_id ? " · merchant " + c.merchant_id : ""}`;
  document.querySelectorAll(".admin").forEach((b) => b.classList.toggle("hidden-role", c.roles !== "ADMIN"));
  $("#new-payment button").disabled = c.roles === "ADMIN";
  state.selected = null;
  $("#detail").classList.add("hidden");
  await refreshAll();
  clearInterval(state.timer);
  state.timer = setInterval(() => refreshLedger().catch(() => {}), 2000);
}

async function refreshPayments() {
  const page = await api("GET", "/api/v1/payments?size=20", null, true);
  state.payments = page.content;
  const tb = $("#payments tbody");
  tb.innerHTML = "";
  for (const p of state.payments) {
    const tr = document.createElement("tr");
    tr.className = "clickable" + (state.selected === p.id ? " sel" : "");
    tr.innerHTML = `<td>${esc(p.orderId)}</td><td>${money(p.amount)}</td><td>${money(p.capturedAmount)}</td>
      <td>${money(p.refundedAmount)}</td><td><span class="badge ${esc(p.status)}">${esc(p.status)}</span></td>`;
    tr.onclick = () => { state.selected = p.id; renderDetail(); refreshPayments(); };
    tb.appendChild(tr);
  }
  renderDetail();
}

function renderDetail() {
  const p = state.payments.find((x) => x.id === state.selected);
  $("#detail").classList.toggle("hidden", !p);
  if (!p) return;
  $("#sel-id").textContent = p.id.slice(0, 8);
  const idx = FLOW.indexOf(p.status);
  $("#states").innerHTML = (p.status === "FAILED" ? ["INITIATED", "FAILED"] : FLOW).map((s) => {
    const cls = s === p.status ? "cur" : idx > FLOW.indexOf(s) && FLOW.indexOf(s) >= 0 ? "done" : "";
    return `<span class="state ${cls}">${s}</span>`;
  }).join("→");
  const isMerchant = state.user.role === "MERCHANT";
  $("#btn-capture").disabled = !isMerchant || p.status !== "AUTHORIZED";
  $("#btn-refund").disabled = !isMerchant || !["CAPTURED", "REFUNDED"].includes(p.status);
  $("#btn-over").disabled = $("#btn-refund").disabled;
  $("#btn-replay").disabled = !state.lastReplay || state.lastReplay.paymentId !== p.id;
}

async function refreshLedger() {
  if (!state.token) return;
  const params = state.user.role === "ADMIN" ? `?tenantId=${state.user.tenant === "system" ? "acme" : state.user.tenant}` : "";
  const [accounts, sum] = await Promise.all([
    api("GET", "/api/v1/ledger/accounts" + params, null, true),
    api("GET", "/api/v1/ledger/summary" + params, null, true).catch(() => null),
  ]);
  $("#summary").innerHTML = sum ? [["Captured", sum.totalReceivables], ["Refunded", sum.totalRepayments], ["Outstanding", sum.outstanding]]
    .map(([k, v]) => `<div class="stat"><b>${money(v)}</b><span>${k}</span></div>`).join("") : "";
  $("#accounts").innerHTML = accounts.map((a) =>
    `<div class="acct"><span>${esc(a.accountType)} <small>(${esc(a.customerId)}${a.allowNegative ? ", may be negative" : ", never negative"})</small></span>
     <b class="${a.balance < 0 ? "neg" : "pos"}">${money(a.balance)}</b></div>`).join("") || "<p class='hint'>No ledger accounts yet - capture a payment.</p>";

  const rows = [];
  for (const a of accounts) {
    const page = await api("GET", `/api/v1/ledger/accounts/${a.id}/entries?size=40`, null, true);
    page.content.forEach((e) => rows.push({ ...e, account: a.accountType }));
  }
  const byTx = new Map();
  rows.forEach((r) => { (byTx.get(r.transactionId) || byTx.set(r.transactionId, []).get(r.transactionId)).push(r); });
  const tb = $("#entries tbody");
  tb.innerHTML = "";
  [...byTx.entries()].sort((a, b) => Math.max(...b[1].map((x) => x.id)) - Math.max(...a[1].map((x) => x.id))).slice(0, 12).forEach(([tx, es]) => {
    const total = es.reduce((s, e) => s + Number(e.amount), 0);
    es.forEach((e, i) => {
      const tr = document.createElement("tr");
      tr.innerHTML = `<td>${i === 0 ? esc(tx.length > 22 ? tx.slice(0, 22) + "…" : tx) : ""}</td><td>${i === 0 ? esc(e.type) : ""}</td>
        <td>${esc(e.account)}</td><td class="${e.amount < 0 ? "neg" : "pos"}">${e.amount > 0 ? "+" : ""}${money(e.amount)}</td>
        <td>${i === 0 ? `<span class="${Math.abs(total) < 0.00005 ? "zero-ok" : "zero-bad"}">${total.toFixed(2)} ${Math.abs(total) < 0.00005 ? "✓" : "✗"}</span>` : ""}</td>`;
      tb.appendChild(tr);
    });
  });
}

async function refreshReports() {
  if (state.user?.role !== "ADMIN") { $("#reports").innerHTML = "<li class='hint'>Sign in as admin to run reconciliation.</li>"; return; }
  const page = await api("GET", "/api/v1/reconciliation/reports", null, true);
  $("#reports").innerHTML = page.content.map((r) => `<li><b>${esc(r.discrepancyType)}</b> <small>${esc(r.details)}</small></li>`).join("")
    || "<li class='hint'>No open discrepancies.</li>";
}

const refreshAll = () => Promise.all([refreshPayments(), refreshLedger(), refreshReports()]).catch((e) => log(e.message, false));

async function guarded(fn) { try { await fn(); } catch (e) { log(`${e.status || ""} ${e.code || ""}: ${e.message}`, false); } await refreshAll(); }

document.querySelectorAll("button.login").forEach((b) => b.onclick = () => guarded(() => login(b.dataset.u, b.dataset.p)));

$("#new-payment").onsubmit = (ev) => {
  ev.preventDefault();
  guarded(async () => {
    const p = await api("POST", "/api/v1/payments", { orderId: "ORD-" + Date.now(), amount: Number($("#amount").value),
      currency: "USD", paymentMethodToken: $("#token").value });
    state.selected = p.id;
  });
};

$("#btn-capture").onclick = () => guarded(async () => {
  const amount = $("#cap-amt").value ? Number($("#cap-amt").value) : null;
  const body = amount ? { amount } : null;
  await api("POST", `/api/v1/payments/${state.selected}/capture`, body);
  state.lastReplay = { paymentId: state.selected, path: `/api/v1/payments/${state.selected}/capture`, body };
});

$("#btn-refund").onclick = () => guarded(async () => {
  const body = { refundId: "R-" + Date.now(), amount: Number($("#ref-amt").value) };
  await api("POST", `/api/v1/payments/${state.selected}/refund`, body);
  state.lastReplay = { paymentId: state.selected, path: `/api/v1/payments/${state.selected}/refund`, body };
});

$("#btn-over").onclick = () => guarded(() =>
  api("POST", `/api/v1/payments/${state.selected}/refund`, { refundId: "R-over-" + Date.now(), amount: 1000000 }));

$("#btn-replay").onclick = () => guarded(async () => {
  const r = state.lastReplay;
  log("replaying the exact same request - expect 200 and NO new ledger entries", true);
  await api("POST", r.path, r.body);
});

$("#btn-settle").onclick = () => guarded(() => api("POST", `/api/v1/payments/${state.selected}/settle`));
$("#btn-recon").onclick = () => guarded(() => api("POST", "/api/v1/reconciliation/run"));
