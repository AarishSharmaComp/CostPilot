import React, { useEffect, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import {
  Activity, AlertTriangle, ArrowDownRight, ArrowUpRight, Bot, Bell,
  BrainCircuit, Check, ChevronDown, ChevronRight, ChevronLeft, CircleDollarSign,
  Database, FileCode2, HardDrive, LayoutDashboard, ListChecks, Menu,
  RefreshCw, Search, Server, ShieldCheck, Sparkles, Terminal, UserRound,
  Eye, EyeOff, LogOut, X, Zap, TrendingDown, TrendingUp
} from "lucide-react";
import {
  AreaChart, Area, LineChart, Line, CartesianGrid,
  ResponsiveContainer, Tooltip, XAxis, YAxis
} from "recharts";
import "./styles.css";
import { api } from "./api.js";

/* =====================================================================
   BACKEND-DRIVEN DATA HELPERS
===================================================================== */

const emptyDashboard = {
  totalCost: 0,
  currency: null,
  resourceCount: 0,
  potentialSavings: 0,
  realizedSavings: 0,
  costTrend: [],
  serviceBreakdown: [],
};

const emptyCostForecast = {
  actualMonthToDateCost: 0,
  remainingForecast: 0,
  forecastedMonthEndCost: 0,
  currency: null,
};


function parseJson(value, fallback = {}) {
  if (!value) return fallback;
  if (typeof value === "object") return value;
  try {
    return JSON.parse(value);
  } catch {
    return fallback;
  }
}

function normalizeRisk(value) {
  const risk = String(value || "LOW").toLowerCase();
  return ["low", "medium", "high"].includes(risk) ? risk : "low";
}

function formatMoneyValue(value, currency) {
  const amount = Number(value || 0);
  if (!currency) return `${amount.toFixed(2)} (currency unavailable)`;
  try {
    return new Intl.NumberFormat("en-IN", {
      style: "currency",
      currency,
      maximumFractionDigits: 2,
    }).format(amount);
  } catch {
    return `${currency} ${amount.toFixed(2)}`;
  }
}

function requestErrorMessage(error, fallback) {
  if (error?.status === 403) return "Your account does not have permission to perform this action.";
  if (error?.status === 503) return "CostPilot is temporarily unavailable. Please try again shortly.";
  if (error?.status === 0) return "Could not connect to the CostPilot backend.";
  return error?.message || fallback;
}

function money(n, currency) {
  return formatMoneyValue(n, currency);
}

function mapResource(resource, metrics = [], resourceCost = 0) {
  const cpuMetrics = metrics
    .filter((m) => m.metricName === "CPUUtilization" && m.value != null)
    .sort((a, b) => new Date(a.timestamp) - new Date(b.timestamp));

  const cpu =
    cpuMetrics.length > 0
      ? cpuMetrics.reduce((sum, metric) => sum + Number(metric.value), 0) / cpuMetrics.length
      : null;

  const type =
    resource.resourceType === "INSTANCE"
      ? "EC2"
      : resource.serviceName || resource.resourceType || "AWS";

  return {
    id: resource.id,
    awsId: resource.resourceId,
    name: resource.resourceName || resource.resourceId,
    type,
    region: resource.availabilityZone
      ? resource.availabilityZone.replace(/[a-z]$/, "")
      : "—",
    env: resource.environment || "Unknown",
    cpu: cpu == null ? null : Number(cpu.toFixed(2)),
    cost: Number(resourceCost || 0),
    status: resource.status || "unknown",
    instance: resource.instanceType || resource.resourceType || "—",
    terraform: Boolean(resource.terraformManaged),
    terraformAddress: resource.terraformAddress,
    launchTime: resource.launchTime,
    raw: resource,
  };
}

function mapRecommendation(recommendation, resourceById, evidence = []) {
  const resource = recommendation.resourceId
    ? resourceById.get(recommendation.resourceId)
    : null;

  const current = parseJson(recommendation.currentConfiguration, {});
  const recommended = parseJson(recommendation.recommendedConfiguration, {});

  const cpuEvidence = evidence.find(
    (item) =>
      item.metricName === "CPUUtilization" ||
      item.evidenceType === "CPU_UTILIZATION"
  );

  const cpu = cpuEvidence?.metricValue == null
    ? null
    : Number(cpuEvidence.metricValue);

  const savings = Number(recommendation.estimatedMonthlySavings || 0);
  const currentCost = Number(recommendation.currentMonthlyCost || 0);
  const newCost = Number(recommendation.estimatedMonthlyCost || 0);

  let from = current.instanceType || resource?.instance || "Current configuration";
  let to =
    recommended.instanceType ||
    recommended.action ||
    "Review recommended configuration";

  if (recommendation.recommendationType === "RIGHTSIZE_EC2" && !recommended.instanceType) {
    to = "Review downsize";
  }

  return {
    id: recommendation.id,
    backendId: recommendation.id,
    resource: resource?.awsId || recommendation.resourceId || "Account-level",
    resourceId: recommendation.resourceId,
    name: resource?.name || recommendation.title,
    type: resource?.type || recommendation.recommendationType || "AWS",
    risk: normalizeRisk(recommendation.riskLevel),
    savings,
    from,
    to,
    cpu,
    network: null,
    runtime: cpuEvidence?.observationStart
      ? `${new Date(cpuEvidence.observationStart).toLocaleString()} → ${new Date(cpuEvidence.observationEnd).toLocaleString()}`
      : "Backend evidence available",
    currentCost,
    newCost,
    confidence: Math.round(Number(recommendation.confidenceScore || 0) * 100),
    env: recommendation.environment || resource?.env || "Unknown",
    terraform: Boolean(recommendation.terraformManaged),
    prodDep: Boolean(recommendation.productionDependency),
    reasoning:
      recommendation.reasoning ||
      recommendation.description ||
      "No reasoning was returned by the backend.",
    status: recommendation.status,
    recommendationType: recommendation.recommendationType,
    evidence,
    raw: recommendation,
  };
}

function normalizeTrend(trend = []) {
  return trend.map((item) => ({
    month: item.date
      ? new Date(`${item.date}T00:00:00`).toLocaleDateString("en-IN", {
          month: "short",
          day: "numeric",
        })
      : "—",
    actual: Number(item.totalCost || 0),
    optimized: Number(item.totalCost || 0),
    forecast: null,
  }));
}

/* =====================================================================
   SMALL SHARED COMPONENTS
===================================================================== */

function Badge({ risk }) {
  return <span className={`badge ${risk}`}><i /> {risk} risk</span>;
}

function PageHeader({ eyebrow, title, subtitle, action }) {
  return (
    <div className="page-header">
      <div><div className="eyebrow">{eyebrow}</div><h1>{title}</h1><p>{subtitle}</p></div>
      {action}
    </div>
  );
}

function Panel({ title, action, children, className = "" }) {
  return (
    <section className={`panel card ${className}`}>
      <div className="panel-head"><h3>{title}</h3>{action}</div>
      {children}
    </section>
  );
}

function KPI({ icon: Icon, label, value, trend, note, tone }) {
  return (
    <div className="kpi card">
      <div className="kpi-top">
        <div className="kpi-icon"><Icon size={17} /></div>
        {trend && <span className={`trend ${tone || "neutral"}`}>
          {tone === "up" ? <ArrowUpRight size={13} /> : tone === "down" ? <ArrowDownRight size={13} /> : null}{trend}
        </span>}
      </div>
      <div className="kpi-value">{value}</div>
      <div className="kpi-label">{label}</div>
      {note && <small>{note}</small>}
    </div>
  );
}

function Toast({ message }) {
  if (!message) return null;
  return <div className="toast"><Check size={16} /> {message}</div>;
}

/* =====================================================================
   RECOMMENDATION DRAWER (slide-over, used from Dashboard / Recommendations / Approvals)
===================================================================== */

function RecommendationDrawer({ rec, close, onApprove, onReject, currency, accountId }) {
  const [reviewLoading, setReviewLoading] = useState(false);
  const [reviewResult, setReviewResult] = useState(null);
  const [reviewError, setReviewError] = useState("");

  if (!rec) return null;

  const runReview = async () => {
    if (!rec.backendId || !accountId || reviewLoading) return;
    setReviewLoading(true);
    setReviewError("");
    setReviewResult(null);
    try {
      const result = await api.reviewRecommendation(rec.backendId, accountId);
      setReviewResult(result);
    } catch (error) {
      setReviewError(error.status === 503
        ? "The AI review service is temporarily unavailable. Try again shortly."
        : "The recommendation could not be reviewed. Check the account and try again.");
    } finally {
      setReviewLoading(false);
    }
  };

  return (
    <div className="drawer-backdrop" onClick={close}>
      <aside className="drawer" onClick={(e) => e.stopPropagation()}>
        <div className="drawer-head">
          <div><Badge risk={rec.risk} /><h2>Why this recommendation?</h2></div>
          <button className="icon-btn" onClick={close}><X size={18} /></button>
        </div>

        <div className="drawer-resource">
          <Server size={17} />
          <div><b>{rec.name}</b><span>{rec.resource} · {rec.from} → {rec.to}</span></div>
        </div>

        <h3 className="drawer-subhead">Evidence</h3>
        {rec.cpu !== null && (
          <div className="evidence">
            <div><span>CPU utilization</span><b>{rec.cpu}%</b></div>
            <div className="bar"><span style={{ width: `${Math.min(rec.cpu * 2, 100)}%` }} /></div>
          </div>
        )}
        {rec.network !== null && (
          <div className="evidence">
            <div><span>Network</span><b>{rec.network} MB/s</b></div>
            <div className="bar"><span style={{ width: `${Math.min(rec.network * 30, 100)}%` }} /></div>
          </div>
        )}
        <div className="evidence">
          <div><span>Runtime / status</span><b>{rec.runtime}</b></div>
        </div>

        <div className="drawer-cost">
          <div><span>Current</span><b>{money(rec.currentCost, currency)}/mo</b></div>
          <div><span>After optimization</span><b>{money(rec.newCost, currency)}/mo</b></div>
          <div className="save"><span>Potential savings</span><b>{money(rec.savings, currency)}/mo</b></div>
        </div>

        <h3 className="drawer-subhead">Agent reasoning</h3>
        <p className="drawer-copy">"{rec.reasoning}"</p>

        <div className="drawer-facts">
          <div><small>Confidence</small><b>{rec.confidence}%</b></div>
          <div><small>Risk</small><b>{rec.risk.toUpperCase()}</b></div>
          <div><small>Terraform managed</small><b>{rec.terraform ? "Yes" : "No"}</b></div>
        </div>

        <section className="agent-review" aria-live="polite">
          <div className="agent-review-head">
            <div>
              <h3 className="drawer-subhead">AI recommendation review</h3>
              <small>NVIDIA Nemotron · free model · advisory only</small>
            </div>
            <button
              className="secondary-btn"
              type="button"
              onClick={runReview}
              disabled={!rec.backendId || !accountId || reviewLoading}
            >
              {reviewLoading ? "Reviewing…" : "Review with AI"}
            </button>
          </div>
          {reviewError && <p className="agent-review-error" role="alert">{reviewError}</p>}
          {reviewResult && (
            <div className="agent-review-result">
              <div className="agent-review-summary">
                <b>{reviewResult.validationStatus.replaceAll("_", " ")}</b>
                <span>{reviewResult.technicallyValid ? "Technically supported" : "Not confirmed"}</span>
              </div>
              <p>{reviewResult.reasoning}</p>
              <small>Confidence adjustment: {reviewResult.confidenceAdjustment > 0 ? "+" : ""}{Math.round(reviewResult.confidenceAdjustment * 100)}%</small>
              {reviewResult.missingEvidence.length > 0 && (
                <div><b>Missing evidence</b><ul>{reviewResult.missingEvidence.map((item, index) => <li key={index}>{item}</li>)}</ul></div>
              )}
              <div><b>Suggested next step</b><p>{reviewResult.suggestedAction}</p></div>
              {reviewResult.safetyConcerns.length > 0 && (
                <div><b>Safety concerns</b><ul>{reviewResult.safetyConcerns.map((item, index) => <li key={index}>{item}</li>)}</ul></div>
              )}
            </div>
          )}
        </section>

        <div className="drawer-actions">
          <button className="secondary-btn" onClick={() => onReject(rec)}>Dismiss</button>
          <button className="primary-btn" onClick={() => onApprove(rec)}><Check size={16} /> Send to Terraform</button>
        </div>
      </aside>
    </div>
  );
}

/* =====================================================================
   PAGES
===================================================================== */

function Dashboard({
  recs,
  tfItems,
  audit,
  dashboard,
  costForecast,
  forecastLoading,
  selectedPeriodCost,
  currency,
  navigate,
  openRec,
  costTrend,
  costTrendDays,
  setCostTrendDays,
  costTrendLoading,
}) {
  const total = Number(dashboard.resourceCount || 0);
  const potentialSavings = Number(dashboard.potentialSavings || recs.reduce((a, r) => a + r.savings, 0));
  const realizedSavings = Number(dashboard.realizedSavings || 0);
  const normalizedCostTrend = normalizeTrend(costTrend);
  const currentCost = Math.max(
  0,
  Number(costForecast?.actualMonthToDateCost || 0)
);

const forecastedMonthEnd = Math.max(
  0,
  Number(costForecast?.forecastedMonthEndCost || 0)
);

  const idle = 0;
  const underutilized = recs.length;

  return (
    <>
      <PageHeader
        eyebrow="OVERVIEW"
        title="Cloud cost intelligence"
        subtitle="Your AWS estate, optimization opportunities, and agent actions in one place."
        action={
          <button className="primary-btn" onClick={() => navigate("Agent Activity")}>
            <BrainCircuit size={16} /> Run analysis
          </button>
        }
      />

      <div className="kpi-grid">
        <KPI
          icon={CircleDollarSign}
          label="Current month spend"
          value={money(selectedPeriodCost, currency)}
          note="Actual AWS spending"
        />

        <KPI
          icon={TrendingUp}
          label="Forecasted month-end"
          value={forecastLoading ? "Loading..." : money(forecastedMonthEnd, costForecast?.currency || currency)}
          note="AWS Cost Explorer forecast"
        />
        <KPI
          icon={TrendingDown}
          label="Potential savings"
          value={money(potentialSavings, currency)}
          note="from active recommendations"
        />
        <KPI
          icon={Zap}
          label="Realized savings"
          value={money(realizedSavings, currency)}
          note="verified savings"
        />
        <KPI
          icon={Server}
          label="Resources"
          value={total}
          note={`${idle} idle · ${underutilized} recommendations`}
        />
      </div>

      <div className="grid-2 main-chart-row">
        <Panel title="Cost trend">
          <div className="chart-legend">
            <span><i className="dot actual" />Actual</span>
          </div>
          <div className="chart">
            <ResponsiveContainer width="100%" height={230}>
              <AreaChart data={costTrend}>
                <defs>
                  <linearGradient id="costFill" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="0%" stopColor="#3fc1f0" stopOpacity=".25" />
                    <stop offset="100%" stopColor="#3fc1f0" stopOpacity="0" />
                  </linearGradient>
                </defs>
                <CartesianGrid stroke="#1a222b" vertical={false} />
                <XAxis dataKey="month" stroke="#5b6878" tickLine={false} axisLine={false} fontSize={12} />
                <YAxis stroke="#5b6878" tickLine={false} axisLine={false} fontSize={12} />
                <Tooltip
                  contentStyle={{ background: "#161d26", border: "1px solid #212b35", borderRadius: 10, fontSize: 12 }}
                  formatter={(value) => money(value, currency)}
                />
                <Area type="monotone" dataKey="actual" stroke="#3fc1f0" fill="url(#costFill)" strokeWidth={2.5} />
              </AreaChart>
            </ResponsiveContainer>
          </div>
        </Panel>

        <Panel
          title="Top opportunities"
          action={
            <button className="text-btn" onClick={() => navigate("Recommendations")}>
              View all <ChevronRight size={14} />
            </button>
          }
        >
          <div className="rec-mini-list">
            {recs.slice(0, 3).map((r) => (
              <button className="rec-mini" key={r.id} onClick={() => openRec(r)}>
                <div><Badge risk={r.risk} /><b>{r.name}</b></div>
                <strong>{money(r.savings, currency)}<small>/mo</small></strong>
              </button>
            ))}
            {recs.length === 0 && (
              <div className="empty-inline">No recommendations have been generated yet.</div>
            )}
          </div>
        </Panel>
      </div>

      <div className="grid-2">
        <Panel
          title="Resource health"
          action={
            <button className="text-btn" onClick={() => navigate("Resources")}>
              View resources <ChevronRight size={14} />
            </button>
          }
        >
          <HealthRow label="Tracked resources" value={total} pct={100} />
          <HealthRow label="Recommendation candidates" value={underutilized} pct={total ? Math.min((underutilized / total) * 100, 100) : 0} />
          <HealthRow label="Idle / unused" value={idle} pct={0} />
        </Panel>

        <Panel
          title="Recent agent action"
          action={
            <button className="text-btn" onClick={() => navigate("Audit Log")}>
              View audit log <ChevronRight size={14} />
            </button>
          }
        >
          <div className="activity-mini">
            {audit.slice(0, 5).map((a, i) => (
              <div className="activity-row" key={i}>
                <span className={`activity-icon ${a.result || "success"}`}><Check size={12} /></span>
                <div><b>{a.action} · {a.resource}</b><small>{a.actor} · {a.time}</small></div>
              </div>
            ))}
            {audit.length === 0 && <div className="empty-inline">No audit activity returned by the backend.</div>}
          </div>
        </Panel>
      </div>
    </>
  );
}

function HealthRow({ label, value, pct }) {
  return (
    <div className="health-row">
      <div><span>{label}</span><b>{value}</b></div>
      <div className="bar"><span style={{ width: `${pct}%` }} /></div>
    </div>
  );
}

function Recommendations({ recs, openRec, currency }) {
  return (
    <>
      <PageHeader
        eyebrow="FINOPS / AGENT"
        title="Savings opportunities"
        subtitle="Every recommendation includes the evidence and reasoning behind it — nothing is a black box."
      />
      <div className="opportunity-summary">
        <div>
          <small>Potential savings</small>
          <strong>
            {money(recs.reduce((a, r) => a + r.savings, 0), currency)}
            <span>/ month</span>
          </strong>
        </div>
        <div className="summary-tags">
          <span>{recs.length} opportunities</span>
          <span>{recs.filter((r) => r.risk === "low").length} low risk</span>
          <span>{recs.filter((r) => r.risk === "medium").length} medium</span>
        </div>
      </div>
      <div className="rec-grid large">
        {recs.map((r) => (
          <button className="rec-card" key={r.id} onClick={() => openRec(r)}>
            <div className="rec-top">
              <Badge risk={r.risk} />
              <strong>{money(r.savings, currency)}<small>/mo</small></strong>
            </div>
            <h3>{r.type} {r.type === "EBS" ? "unattached" : "optimization"}</h3>
            <p>{r.name} · {r.resource}</p>
            <div className="resource-change">
              <span>{r.from}</span><ChevronRight size={14} /><b>{r.to}</b>
            </div>
            <div className="rec-evidence">
              {r.cpu !== null && <span>CPU {r.cpu}%</span>}
              <span>Confidence {r.confidence}%</span>
            </div>
            <div className="rec-bottom">
              <span>Agent reasoning available</span><ChevronRight size={15} />
            </div>
          </button>
        ))}
        {recs.length === 0 && (
          <div className="empty-state">
            <Check size={22} />
            No active recommendations. Run resource sync, metric sync, and recommendation generation from the backend.
          </div>
        )}
      </div>
    </>
  );
}

function Resources({ resources, navigate, openResource, onSync, syncing, currency }) {
  const [query, setQuery] = useState("");
  const [type, setType] = useState("All");

  const types = ["All", ...Array.from(new Set(resources.map((r) => r.type))).filter(Boolean)];

  const filtered = resources.filter((r) =>
    (type === "All" || r.type === type) &&
    `${r.name} ${r.awsId}`.toLowerCase().includes(query.toLowerCase())
  );

  return (
    <>
      <PageHeader
        eyebrow="INFRASTRUCTURE"
        title="Resources"
        subtitle="A unified inventory of your AWS estate and optimization state."
        action={
          <button className="secondary-btn" onClick={onSync} disabled={syncing}>
            <RefreshCw size={16} /> {syncing ? "Syncing…" : "Sync AWS"}
          </button>
        }
      />
      <div className="resource-tabs">
        {types.map((t) => (
          <span key={t} className={type === t ? "active" : ""} onClick={() => setType(t)}>
            {t} <b>{t === "All" ? resources.length : resources.filter((r) => r.type === t).length}</b>
          </span>
        ))}
      </div>
      <Panel
        title="Resource inventory"
        action={
          <div className="table-search">
            <Search size={14} />
            <input value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Search resources…" />
          </div>
        }
      >
        <div className="table-wrap">
          <table>
            <thead>
              <tr><th>Resource</th><th>Type</th><th>Region</th><th>Environment</th><th>Utilization</th><th>Cost</th><th>Status</th></tr>
            </thead>
            <tbody>
              {filtered.map((r) => (
                <tr
                  key={r.id}
                  className={r.type === "EC2" ? "clickable" : ""}
                  onClick={() => r.type === "EC2" && openResource(r)}
                >
                  <td><b>{r.name}</b><small>{r.awsId}</small></td>
                  <td><TypeIcon type={r.type} /> {r.type}</td>
                  <td>{r.region}</td>
                  <td><span className={`env ${String(r.env).toLowerCase()}`}>{r.env}</span></td>
                  <td>{r.cpu !== null ? `${r.cpu}% CPU` : "—"}</td>
                  <td>{money(r.cost, currency)}</td>
                  <td><span className={`status ${String(r.status).toLowerCase()}`}>{r.status}</span></td>
                </tr>
              ))}
              {filtered.length === 0 && (
                <tr>
                  <td colSpan="7">
                    <div className="empty-inline">No AWS resources returned by the backend.</div>
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
      </Panel>
    </>
  );
}

function TypeIcon({ type }) {
  const I = type === "EC2" ? Server : type === "RDS" ? Database : type === "EBS" ? HardDrive : Zap;
  return <I size={14} className="inline-icon" />;
}

function ResourceDetail({ resource, metrics, navigate, onGenerate, currency }) {
  if (!resource) return null;

  const cpuMetrics = metrics
    .filter((m) => m.metricName === "CPUUtilization")
    .slice()
    .sort((a, b) => new Date(a.timestamp) - new Date(b.timestamp));

  const cpuAverage = cpuMetrics.length
    ? cpuMetrics.reduce((sum, m) => sum + Number(m.value || 0), 0) / cpuMetrics.length
    : null;

  const cpuSeries = cpuMetrics.map((m, i) => ({
    day: m.timestamp ? new Date(m.timestamp).toLocaleDateString("en-IN", { day: "2-digit", month: "short" }) : `${i + 1}`,
    cpu: Number(m.value || 0),
  }));

  return (
    <>
      <button className="back-btn" onClick={() => navigate("Resources")}><ChevronLeft size={14} /> Resources</button>
      <PageHeader
        eyebrow={`${resource.type} / ${resource.awsId}`}
        title={resource.name}
        subtitle={`${resource.instance} · ${resource.region} · ${resource.terraform ? "Terraform managed" : "Not Terraform managed"}`}
        action={<span className="running"><i />{resource.status}</span>}
      />
      <div className="metric-grid">
        <div className="metric card">
          <span>CPU utilization</span>
          <strong>{cpuAverage == null ? "—" : `${cpuAverage.toFixed(2)}%`}</strong>
          <small>{cpuMetrics.length ? `${cpuMetrics.length} CloudWatch points` : "No metrics synced"}</small>
        </div>
        <div className="metric card">
          <span>Network</span>
          <strong>—</strong>
          <small>Not synced yet</small>
        </div>
        <div className="metric card">
          <span>Monthly cost</span>
          <strong>{money(resource.cost, currency)}</strong>
          <small>cost records linked to resource</small>
        </div>
        <div className="metric card">
          <span>Environment</span>
          <strong>{resource.env}</strong>
          <small>AWS resource metadata</small>
        </div>
      </div>

      <div className="grid-2">
        <Panel title="CPU utilization">
          <div className="chart">
            {cpuSeries.length === 0 ? (
              <div className="empty-inline">No CPU metrics have been synchronized for this resource.</div>
            ) : (
              <ResponsiveContainer width="100%" height={230}>
                <LineChart data={cpuSeries}>
                  <CartesianGrid stroke="#1a222b" vertical={false} />
                  <XAxis dataKey="day" stroke="#5b6878" tickLine={false} axisLine={false} fontSize={11} />
                  <YAxis domain={[0, 100]} stroke="#5b6878" tickLine={false} axisLine={false} fontSize={11} />
                  <Tooltip contentStyle={{ background: "#161d26", border: "1px solid #212b35", borderRadius: 10, fontSize: 12 }} />
                  <Line dataKey="cpu" stroke="#3fc1f0" strokeWidth={2.5} dot={false} />
                </LineChart>
              </ResponsiveContainer>
            )}
          </div>
        </Panel>

        <section className="ai-analysis card">
          <div className="ai-head">
            <span className="ai-badge"><Sparkles size={13} /> BACKEND ANALYSIS</span>
            <span className="confidence">{cpuAverage == null ? "No metric evidence" : "Metric evidence available"}</span>
          </div>
          <h3>{resource.type} <code>{resource.instance}</code></h3>
          <p>
            This view is now backed by the AWS resource inventory and CloudWatch data stored by CostPilot.
            Recommendations are generated separately by the backend rule engine.
          </p>
          <div className="ai-facts">
            <div><small>CPU points</small><b>{cpuMetrics.length}</b></div>
            <div><small>Terraform</small><b>{resource.terraform ? "YES" : "NO"}</b></div>
            <div><small>Region</small><b>{resource.region}</b></div>
          </div>
          <button className="primary-btn full" onClick={() => onGenerate(resource)}>
            <FileCode2 size={16} /> Generate Terraform plan
          </button>
        </section>
      </div>
    </>
  );
}

function TerraformCenter({ items }) {
  const pending = items.filter((i) => i.stage !== "done").length;

  return (
    <>
      <PageHeader
        eyebrow="INFRASTRUCTURE"
        title="Terraform Center"
        subtitle="Terraform execution is intentionally read-only until the backend Terraform job, plan, approval, and apply APIs are connected."
      />
      <div className="kpi-grid four">
        <KPI icon={Server} label="Managed resources" value="—" note="Terraform inventory API pending" />
        <KPI icon={AlertTriangle} label="Drift detected" value="—" note="Terraform state API pending" />
        <KPI icon={ListChecks} label="Pending changes" value={pending} />
        <KPI icon={RefreshCw} label="Last plan" value="—" note="Terraform plan API pending" />
      </div>

      {items.length === 0 && (
        <div className="empty-state">
          <FileCode2 size={22} />
          No Terraform jobs are available from the backend yet. Recommendations are already connected; the next execution layer is the Terraform job API.
        </div>
      )}

      {items.map((item) => (
        <Panel key={item.id} title={item.resource} action={<Badge risk={item.risk} />}>
          <pre className="diff-box">
            <span className="remove">- {item.field} = "{item.from}"</span>{"\n"}
            <span className="add">+ {item.field} = "{item.to}"</span>
          </pre>
          <div className="tf-meta">
            <span>Reason <b>{item.reason}</b></span>
            <span>Estimated savings <b>{money(item.savings)}/month</b></span>
          </div>
          <div className="tf-foot">
            <span className="badge low"><i /> Backend job pending</span>
          </div>
        </Panel>
      ))}
    </>
  );
}

function AgentActivity({ accountId }) {
  const [question, setQuestion] = useState(
    "Summarize this account's AWS billing and identify the main cost drivers."
  );
  const [analysis, setAnalysis] = useState("");
  const [analysisError, setAnalysisError] = useState("");
  const [analysisLoading, setAnalysisLoading] = useState(false);

  const runAnalysis = async (event) => {
    event.preventDefault();
    const trimmedQuestion = question.trim();
    if (!accountId || trimmedQuestion.length < 5 || analysisLoading) return;

    setAnalysisLoading(true);
    setAnalysisError("");
    setAnalysis("");
    try {
      const result = await api.analyzeAccount(trimmedQuestion, accountId);
      setAnalysis(result.analysis || "The agent returned an empty analysis.");
    } catch (error) {
      setAnalysisError(error.status === 503
        ? "The AI analysis service is temporarily unavailable. Check the agent configuration and try again."
        : error.status === 404
          ? "The selected AWS account could not be found."
          : "The analysis could not be completed. Check the connection and try again.");
    } finally {
      setAnalysisLoading(false);
    }
  };

  return (
    <>
      <PageHeader
        eyebrow="AGENT"
        title="Account analysis"
        subtitle="Ask the free Nemotron model to analyze stored billing data for the selected account."
      />
      <Panel title="Billing analysis" action={<span className="live"><i /> FREE MODEL</span>}>
        <form className="agent-analysis-form" onSubmit={runAnalysis}>
          <label htmlFor="agent-analysis-question">Question</label>
          <textarea
            id="agent-analysis-question"
            value={question}
            onChange={(event) => setQuestion(event.target.value)}
            maxLength={4000}
            minLength={5}
            rows={3}
            required
            disabled={!accountId || analysisLoading}
          />
          {!accountId && <small>Select an AWS account before running an analysis.</small>}
          <button className="primary-btn" type="submit" disabled={!accountId || analysisLoading || question.trim().length < 5}>
            <BrainCircuit size={15} /> {analysisLoading ? "Analyzing…" : "Run account analysis"}
          </button>
        </form>
        {analysisError && <p className="agent-analysis-error" role="alert">{analysisError}</p>}
        {analysis && <div className="agent-analysis-result" aria-live="polite">{analysis}</div>}
      </Panel>
    </>
  );
}

function Approvals({ recs, openRec, currency }) {
  return (
    <>
      <PageHeader
        eyebrow="GOVERNANCE"
        title="Approvals"
        subtitle={`${recs.length} action${recs.length !== 1 ? "s" : ""} awaiting your decision.`}
      />
      <div className="approval-banner">
        <ShieldCheck size={20} />
        <div>
          <b>Production changes require approval</b>
          <span>Recommendations are loaded from the Spring Boot backend. Approval persistence will be connected when the backend approval workflow is implemented.</span>
        </div>
      </div>
      {recs.length === 0 && (
        <div className="empty-state"><Check size={22} />Nothing waiting on you right now.</div>
      )}
      <div className="approval-grid">
        {recs.map((r) => (
          <div className="approval-card card" key={r.id}>
            <div className="rec-top">
              <Badge risk={r.risk} />
              <strong>{money(r.savings, currency)}<small>/mo</small></strong>
            </div>
            <h3>{r.type} · {r.name}</h3>
            <p>{r.from} → {r.to}</p>
            <div className="approval-meta">
              <span>Requested by <b>{r.generatedBy || "Backend"}</b></span>
              <span>{r.status}</span>
            </div>
            <button className="primary-btn full" onClick={() => openRec(r)}>Review recommendation</button>
          </div>
        ))}
      </div>
    </>
  );
}

function Forecast({ dashboard, currency, costForecast, forecastLoading }) {
  const forecastCurrency = costForecast?.currency || currency;
  const current = Number(
    costForecast?.actualMonthToDateCost ?? dashboard.monthlyUsage ?? 0
  );
  const forecastedMonthEnd = Number(costForecast?.forecastedMonthEndCost || 0);
  const costTrend = (dashboard.costTrend || []).map((item) => ({
    month: item.date,
    actual: Number(item.totalCost || 0),
  }));

  return (
    <>
      <PageHeader eyebrow="FINOPS" title="Cost forecast" subtitle="Projected spend versus current trajectory and optimization scenarios." />
      <div className="forecast-hero card">
        <div><small>Current spend</small><strong>{money(current, forecastCurrency)}</strong></div>
        <div className="forecast-arrow">→</div>
        <div><small>Month-end forecast</small><strong>{forecastLoading ? "Loading..." : costForecast?.currency ? money(forecastedMonthEnd, forecastCurrency) : "Unavailable"}</strong></div>
        <div className="budget"><small>Budget</small><strong>—</strong><span>Budget API not connected yet</span></div>
      </div>
      <Panel title="Cost trajectory">
        <div className="chart tall">
          {costTrend.length === 0 ? (
            <div className="empty-inline">No cost trend data returned by the backend.</div>
          ) : (
            <ResponsiveContainer width="100%" height={300}>
              <LineChart data={costTrend}>
                <CartesianGrid stroke="#1a222b" vertical={false} />
                <XAxis dataKey="month" stroke="#5b6878" tickLine={false} axisLine={false} fontSize={12} />
                <YAxis stroke="#5b6878" tickLine={false} axisLine={false} fontSize={12} />
                <Tooltip
                  contentStyle={{ background: "#161d26", border: "1px solid #212b35", borderRadius: 10, fontSize: 12 }}
                  formatter={(value) => money(value, currency)}
                />
                <Line dataKey="actual" stroke="#3fc1f0" strokeWidth={2.5} dot={false} />
              </LineChart>
            </ResponsiveContainer>
          )}
        </div>
      </Panel>
      <div className="insight">
        <Sparkles size={19} />
        <div>
          <b>Backend status</b>
          <p>
            Forecast and current spend use the selected account's AWS Cost Explorer response.
            The trend chart uses that account's synchronized cost records.
          </p>
        </div>
      </div>
    </>
  );
}

function AuditLog({ rows }) {
  return (
    <>
      <PageHeader eyebrow="GOVERNANCE" title="Audit log" subtitle="Every action the agent or a human took, in order." />
      <Panel title="Recent events">
        <div className="table-wrap">
          <table>
            <thead><tr><th>Time</th><th>Actor</th><th>Action</th><th>Resource</th><th>Result</th></tr></thead>
            <tbody>
              {rows.map((r, i) => (
                <tr key={i}>
                  <td className="mono">{r.time}</td>
                  <td><b>{r.actor}</b></td>
                  <td>{r.action}</td>
                  <td className="mono">{r.resource}</td>
                  <td><span className={`status ${r.result}`}>{r.result}</span></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Panel>
    </>
  );
}

/* =====================================================================
   SIDEBAR / TOPBAR / SHELL
===================================================================== */

const NAV = [
  { title: "OVERVIEW", items: [["Dashboard", LayoutDashboard]] },
  { title: "FINOPS", items: [["Recommendations", TrendingDown], ["Forecast", TrendingUp]] },
  { title: "INFRASTRUCTURE", items: [["Resources", Server], ["Terraform Center", FileCode2]] },
  { title: "AGENT", items: [["Agent Activity", Activity], ["Approvals", ListChecks]] },
  { title: "RECORDS", items: [["Audit Log", Terminal]] },
];

function Sidebar({ page, navigate, mobileOpen, closeMobile, badges }) {
  return (
    <aside className={`sidebar ${mobileOpen ? "open" : ""}`}>
      <div className="brand">
        <div className="brand-mark"><Sparkles size={18} /></div>
        <div><strong>CostPilot</strong><span>FINOPS AGENT</span></div>
        <button className="mobile-close" onClick={closeMobile}><X size={18} /></button>
      </div>
      <nav>
        {NAV.map((g) => (
          <div className="nav-group" key={g.title}>
            <div className="nav-label">{g.title}</div>
            {g.items.map(([name, Icon]) => (
              <button key={name} className={`nav-item ${page === name ? "active" : ""}`} onClick={() => navigate(name)}>
                <Icon size={16} /><span>{name}</span>
                {badges[name] > 0 && <em>{badges[name]}</em>}
              </button>
            ))}
          </div>
        ))}
      </nav>
      <div className="agent-status"><span className="online-dot" /><div><b>Agent online</b><small>Monitoring AWS</small></div></div>
    </aside>
  );
}

function Select({ value, setValue, options }) {
  return (
    <label className="select">
      <select value={value} onChange={(e) => setValue(e.target.value)}>
        {options.map((option) => {
          const item = typeof option === "string"
            ? { value: option, label: option }
            : option;
          return <option key={item.value} value={item.value}>{item.label}</option>;
        })}
      </select>
      <ChevronDown size={13} />
    </label>
  );
}

function Topbar({
  onMenu,
  onChat,
  account,
  setAccount,
  accountOptions,
  accountLabel,
  region,
  setRegion,
  regions,
  regionsLoading,
  regionsError,
  regionSyncing,
  regionUpdatingCode,
  onSyncRegions,
  onToggleRegion,
  period,
  setPeriod,
  user,
  onLogout,
  logoutLoading,
  logoutError,
}) {
  const [profileOpen, setProfileOpen] = useState(false);
  const [regionManagerOpen, setRegionManagerOpen] = useState(false);
  useEffect(() => setRegionManagerOpen(false), [account]);
  const displayName = [user?.firstName, user?.lastName].filter(Boolean).join(" ") || user?.email || "Account";
  const initials = displayName.trim().slice(0, 1).toUpperCase() || "U";
  const enabledRegionOptions = regions
    .filter((item) => item.enabled)
    .map((item) => item.code);

  return (
    <header className="topbar">
      <button className="menu-btn" onClick={onMenu}><Menu size={20} /></button>
      <div className="search-box"><Search size={16} /><input placeholder="Search resources…" /></div>
      <Select
        value={account || ""}
        setValue={setAccount}
        options={accountOptions.length ? accountOptions : [{ value: "", label: accountLabel }]}
      />
      <div className="region-tools">
        <Select
          value={region}
          setValue={setRegion}
          options={["All regions", ...enabledRegionOptions]}
        />
        <button
          className="icon-btn"
          type="button"
          aria-label="Manage regions for selected AWS account"
          aria-haspopup="dialog"
          aria-expanded={regionManagerOpen}
          disabled={!account}
          onClick={() => setRegionManagerOpen((open) => !open)}
        >
          <ListChecks size={17} />
        </button>
        {regionManagerOpen && (
          <div className="region-manager" role="dialog" aria-label="AWS region configuration">
            <div className="region-manager-head">
              <div><strong>AWS regions</strong><small>{accountLabel}</small></div>
              <button className="icon-btn" type="button" aria-label="Close region settings" onClick={() => setRegionManagerOpen(false)}>
                <X size={16} />
              </button>
            </div>
            <button
              className="secondary-btn region-discover"
              type="button"
              onClick={onSyncRegions}
              disabled={regionSyncing || regionsLoading}
            >
              <RefreshCw size={14} />
              {regionSyncing ? "Discovering…" : "Discover regions"}
            </button>
            <p className="region-policy-note">
              First discovery enables only this account’s configured default region, if AWS returns it.
              Otherwise no region is enabled automatically. Newly available regions stay off until enabled here.
            </p>
            {regionsError && <p className="region-error" role="alert">{regionsError}</p>}
            {regionsLoading ? (
              <p className="region-empty">Loading this account’s regions…</p>
            ) : regions.length === 0 ? (
              <p className="region-empty">No regions discovered for this account yet.</p>
            ) : (
              <div className="region-list">
                {regions.map((item) => (
                  <label className="region-row" key={item.code}>
                    <span><strong>{item.name}</strong><small>{item.code}</small></span>
                    <input
                      type="checkbox"
                      checked={item.enabled}
                      disabled={Boolean(regionUpdatingCode) || regionSyncing || regionsLoading}
                      aria-label={`${item.enabled ? "Disable" : "Enable"} ${item.code}`}
                      onChange={(event) => onToggleRegion(item, event.target.checked)}
                    />
                  </label>
                ))}
              </div>
            )}
          </div>
        )}
      </div>
      <Select
        value={period}
        setValue={setPeriod}
        options={["Last 7 days", "Last 30 days", "Last 90 days","Current month"]}
      />
      <button className="icon-btn notification"><Bell size={17} /><span>0</span></button>
      <button className="chat-top" onClick={onChat}><Sparkles size={16} /> Copilot</button>
      <div className="profile-menu-wrap">
        <button
          className="profile-trigger"
          type="button"
          aria-label="Open user menu"
          aria-haspopup="menu"
          aria-expanded={profileOpen}
          onClick={() => setProfileOpen((open) => !open)}
        >
          <span className="avatar">{initials}</span>
          <ChevronDown size={13} />
        </button>
        {profileOpen && (
          <div className="profile-menu" role="menu">
            <div className="profile-details">
              <b>{displayName}</b>
              <span>{user?.email}</span>
              <small>{user?.role}</small>
            </div>
            {logoutError && <p className="profile-error" role="alert">{logoutError}</p>}
            <button
              className="profile-logout"
              type="button"
              role="menuitem"
              onClick={onLogout}
              disabled={logoutLoading}
            >
              <LogOut size={15} /> {logoutLoading ? "Signing out…" : "Sign out"}
            </button>
          </div>
        )}
      </div>
    </header>
  );
}

function Chat({ close, accountId }) {
  const [input, setInput] = useState("");
  const [messages, setMessages] = useState([
    {
      role: "agent",
      content: "Hi! I'm your CostPilot FinOps Agent. Ask me anything about cloud costs or AWS.",
    },
  ]);
  const [loading, setLoading] = useState(false);
  const suggestedQuestions = [
  "How much have I spent on AWS?",
  "Which five AWS services cost me the most?",
  "How much did I spend last month?",
  "Which services cost me the most last month?",
  "How can I reduce my AWS costs?",
  "Explain my AWS credits and gross usage.",
];

  const send = async () => {
    const message = input.trim();

    if (!message || loading) return;

    if (!accountId) {
      setMessages((prev) => [
        ...prev,
        { role: "agent", content: "Select an AWS account before asking about its costs." },
      ]);
      return;
    }

    setMessages((prev) => [
      ...prev,
      { role: "user", content: message },
    ]);
    setInput("");
    setLoading(true);

    try {
      const data = await api.chatWithAgent(message, accountId);

      setMessages((prev) => [
        ...prev,
        {
          role: "agent",
          content:
            data.response ||
            data.answer ||
            data.message ||
            data.analysis ||
            "The agent returned an empty response.",
        },
      ]);
    } catch (error) {
      let agentMessage = "I couldn't complete that request. Please try again shortly.";
      if (error.status === 403) {
        agentMessage = "You don't have permission to use the agent for this request.";
      } else if (error.status === 404) {
        agentMessage = "The selected AWS account could not be found.";
      } else if (error.status === 503) {
        agentMessage = "The FinOps Agent is temporarily unavailable. Please try again shortly.";
      } else if (error.status === 0) {
        agentMessage = "CostPilot could not reach the FinOps Agent. Please try again shortly.";
      }
      setMessages((prev) => [
        ...prev,
        {
          role: "agent",
          content: agentMessage,
        },
      ]);
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="copilot-backdrop" onClick={close}>
      <aside
        className="copilot"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="copilot-head">
          <div>
            <span className="ai-badge">
              <Sparkles size={13} /> FINOPS AGENT
            </span>
            <h2>Copilot</h2>
          </div>

          <button className="icon-btn" onClick={close}>
            <X size={18} />
          </button>
        </div>

        <div className="chat-messages">
          {messages.map((message, index) => (
            <div
              key={index}
              className={`message ${message.role}`}
            >
              {message.role === "agent" && (
                <span>
                  <Bot size={15} />
                </span>
              )}

              <p>{message.content}</p>
            </div>
          ))}
          {messages.length === 1 && !loading && (

          <div className="suggested-questions">
            <p>Try asking</p>
            {suggestedQuestions.map((question) => (
              <button
                key={question}
                type="button"
                className="suggested-question"
                onClick={() => {
                  setInput(question);
                }}
              >
                {question}
              </button>
            ))}
          </div>
        )}

          {loading && (
            <div className="message agent">
              <span>
                <Bot size={15} />
              </span>
              <p>Analyzing your question...</p>
            </div>
          )}
        </div>

        <div className="chat-input">
          <input
            value={input}
            onChange={(e) => setInput(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter") send();
            }}
            placeholder="Ask anything about your cloud..."
            disabled={loading}
          />

          <button onClick={send} disabled={loading || !input.trim()}>
            <ChevronRight size={16} />
          </button>
        </div>
      </aside>
    </div>
  );
}

function LoginPage({ onLogin }) {
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(false);

  const submit = async (event) => {
    event.preventDefault();
    if (loading) return;

    const normalizedEmail = email.trim().toLowerCase();
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(normalizedEmail)) {
      setError("Enter a valid email address.");
      return;
    }
    if (!password) {
      setError("Enter your password.");
      return;
    }

    setLoading(true);
    setError("");
    try {
      const profile = await api.login(normalizedEmail, password);
      setPassword("");
      onLogin(profile);
    } catch (err) {
      if (err.status === 429) {
        setError("Too many sign-in attempts. Please wait a little and try again.");
      } else if (err.status === 401 || err.status === 400) {
        setError("Email or password is incorrect.");
      } else if (err.status === 503) {
        setError("Sign-in is temporarily unavailable. Please try again shortly.");
      } else if (err.status === 0) {
        setError("Could not reach CostPilot. Check your connection and try again.");
      } else {
        setError("Could not sign in. Please try again.");
      }
    } finally {
      setLoading(false);
    }
  };

  return (
    <main className="auth-page">
      <section className="auth-card" aria-labelledby="login-title">
        <div className="auth-brand-mark"><ShieldCheck size={23} /></div>
        <p className="auth-eyebrow">CLOUD FINANCIAL OPERATIONS</p>
        <h1 id="login-title">Welcome to CostPilot</h1>
        <p className="auth-subtitle">Sign in to continue to your cloud cost dashboard.</p>

        <form className="login-form" onSubmit={submit} noValidate>
          <label htmlFor="login-email">Email</label>
          <input
            id="login-email"
            name="email"
            type="email"
            autoComplete="username"
            inputMode="email"
            value={email}
            onChange={(event) => setEmail(event.target.value)}
            placeholder="name@company.com"
            required
            disabled={loading}
          />

          <label htmlFor="login-password">Password</label>
          <div className="password-field">
            <input
              id="login-password"
              name="password"
              type={showPassword ? "text" : "password"}
              autoComplete="current-password"
              value={password}
              onChange={(event) => setPassword(event.target.value)}
              placeholder="Enter your password"
              required
              disabled={loading}
            />
            <button
              type="button"
              className="password-toggle"
              aria-label={showPassword ? "Hide password" : "Show password"}
              aria-pressed={showPassword}
              onClick={() => setShowPassword((visible) => !visible)}
              disabled={loading}
            >
              {showPassword ? <EyeOff size={17} /> : <Eye size={17} />}
            </button>
          </div>

          {error && <div className="login-error" role="alert">{error}</div>}
          <button className="primary-btn login-submit" type="submit" disabled={loading}>
            {loading && <RefreshCw size={15} className="spin" />}
            {loading ? "Signing in…" : "Sign in"}
          </button>
        </form>
        <p className="auth-footnote">Access is provided by your CostPilot administrator.</p>
      </section>
    </main>
  );
}

function AuthenticatedRoot() {
  const [authState, setAuthState] = useState("checking");
  const [user, setUser] = useState(null);
  const [path, setPath] = useState(window.location.pathname);
  const [authError, setAuthError] = useState("");
  const [logoutLoading, setLogoutLoading] = useState(false);
  const [logoutError, setLogoutError] = useState("");
  const unauthorizedHandled = useRef(false);

  const navigateTo = (nextPath, replace = false) => {
    if (window.location.pathname !== nextPath) {
      if (replace) window.history.replaceState({}, "", nextPath);
      else window.history.pushState({}, "", nextPath);
    }
    setPath(nextPath);
  };

  useEffect(() => {
    const onPopState = () => setPath(window.location.pathname);
    window.addEventListener("popstate", onPopState);
    return () => window.removeEventListener("popstate", onPopState);
  }, []);

  useEffect(() => {
    let active = true;
    api.setUnauthorizedHandler(() => {
      if (!active || unauthorizedHandled.current) return;
      unauthorizedHandled.current = true;
      setUser(null);
      setAuthState("unauthenticated");
      setLogoutError("");
      navigateTo("/login", true);
    });

    api.getCurrentUser()
      .then((profile) => {
        if (!active) return;
        setUser(profile);
        setAuthError("");
        setAuthState("authenticated");
      })
      .catch((err) => {
        if (!active) return;
        if (err.status === 401) {
          setUser(null);
          setAuthState("unauthenticated");
          navigateTo("/login", true);
        } else {
          setAuthError(err.status === 503
            ? "CostPilot is temporarily unavailable. Your session has not been changed."
            : err.message || "Could not check your CostPilot session.");
          setAuthState("unavailable");
        }
      });

    return () => {
      active = false;
      api.setUnauthorizedHandler(null);
    };
  }, []);

  useEffect(() => {
    if (authState === "authenticated" && path === "/login") navigateTo("/", true);
    if (authState === "unauthenticated" && path !== "/login") navigateTo("/login", true);
  }, [authState, path]);

  const handleLogin = (profile) => {
    unauthorizedHandled.current = false;
    setUser(profile);
    setAuthError("");
    setLogoutError("");
    setAuthState("authenticated");
    navigateTo("/", true);
  };

  const retrySessionCheck = () => {
    setAuthState("checking");
    setAuthError("");
    api.getCurrentUser()
      .then((profile) => {
        setUser(profile);
        setAuthState("authenticated");
      })
      .catch((err) => {
        if (err.status === 401) {
          setUser(null);
          setAuthState("unauthenticated");
          navigateTo("/login", true);
        } else {
          setAuthError(err.status === 503
            ? "CostPilot is temporarily unavailable. Your session has not been changed."
            : err.message || "Could not check your CostPilot session.");
          setAuthState("unavailable");
        }
      });
  };

  const handleLogout = async () => {
    if (logoutLoading) return;
    setLogoutLoading(true);
    setLogoutError("");
    try {
      await api.logout();
      setUser(null);
      setAuthState("unauthenticated");
      navigateTo("/login", true);
    } catch (err) {
      if (err.status === 401) {
        setUser(null);
        setAuthState("unauthenticated");
        navigateTo("/login", true);
      } else {
        setLogoutError(err.status === 503
          ? "Sign out is temporarily unavailable. Please retry."
          : "Could not sign out. Please retry when the service is available.");
      }
    } finally {
      setLogoutLoading(false);
    }
  };

  if (authState === "checking") {
    return <main className="auth-loading"><RefreshCw size={19} className="spin" /> Checking your CostPilot session…</main>;
  }

  if (authState === "unavailable") {
    return (
      <main className="auth-loading auth-unavailable">
        <div className="auth-check-card">
          <AlertTriangle size={22} />
          <h1>CostPilot is unavailable</h1>
          <p>{authError}</p>
          <button className="primary-btn" type="button" onClick={retrySessionCheck}>
            <RefreshCw size={15} /> Try again
          </button>
        </div>
      </main>
    );
  }

  if (authState === "unauthenticated") {
    return <LoginPage onLogin={handleLogin} />;
  }

  return (
    <App
      user={user}
      onLogout={handleLogout}
      logoutLoading={logoutLoading}
      logoutError={logoutError}
    />
  );
}

/* =====================================================================
   APP — this is where the state loop lives. Every page reads from the
   same recs / tfItems / audit state, so an approval anywhere in the
   app is reflected everywhere else immediately.
===================================================================== */

function App({ user, onLogout, logoutLoading, logoutError }) {
  const [page, setPage] = useState("Dashboard");
  const [mobileOpen, setMobileOpen] = useState(false);
  const [chatOpen, setChatOpen] = useState(false);
  const [drawerRec, setDrawerRec] = useState(null);
  const [selectedResource, setSelectedResource] = useState(null);
  const [selectedResourceMetrics, setSelectedResourceMetrics] = useState([]);
  const [toast, setToast] = useState("");

  const [accounts, setAccounts] = useState([]);
  const [accountId, setAccountId] = useState("");
  const [region, setRegion] = useState("All regions");
  const [regionConfigurations, setRegionConfigurations] = useState([]);
  const [regionConfigurationsLoading, setRegionConfigurationsLoading] = useState(false);
  const [regionConfigurationsError, setRegionConfigurationsError] = useState("");
  const [regionDiscoveryLoading, setRegionDiscoveryLoading] = useState(false);
  const [regionUpdatingCode, setRegionUpdatingCode] = useState("");
  const [period, setPeriod] = useState("Last 30 days");

  const [dashboard, setDashboard] = useState(emptyDashboard);
  const [costTrendDays, setCostTrendDays] = useState(30);
  const [costTrendLoading, setCostTrendLoading] = useState(false);
  const [costTrend, setCostTrend] = useState([]);
  const [selectedPeriodCost, setSelectedPeriodCost] = useState(0);
  const [costLoading, setCostLoading] = useState(false);
  const [costForecast, setCostForecast] = useState(emptyCostForecast);

const [forecastLoading, setForecastLoading] = useState(false);
  const [resources, setResources] = useState([]);
  const [recs, setRecs] = useState([]);
  const [audit, setAudit] = useState([]);
  const [tfItems, setTfItems] = useState([]);

  const [loading, setLoading] = useState(true);
  const [syncing, setSyncing] = useState(false);
  const [error, setError] = useState("");
  const [errorStatus, setErrorStatus] = useState(null);

  const dashboardRequestSequence = useRef(0);
  const costTrendRequestSequence = useRef(0);
  const selectedCostRequestSequence = useRef(0);
  const forecastRequestSequence = useRef(0);
  const resourceDetailRequestSequence = useRef(0);
  const regionRequestSequence = useRef(0);
  const regionDiscoverySequence = useRef(0);
  const regionUpdateSequence = useRef(0);
  const activeAccountId = useRef(accountId);

  const showToast = (msg) => {
    setToast(msg);
    setTimeout(() => setToast(""), 3000);
  };

  const navigate = (name) => {
    setPage(name);
    setMobileOpen(false);
  };

  const loadData = async (selectedAccountId = accountId) => {
    const requestId = ++dashboardRequestSequence.current;
    const isCurrentRequest = () => requestId === dashboardRequestSequence.current;
    setLoading(true);
    setError("");
    setErrorStatus(null);

    try {
      const accountsData = await api.getAccounts();
      if (!isCurrentRequest()) return;
      const resolvedAccounts = Array.isArray(accountsData) ? accountsData : [];
      setAccounts(resolvedAccounts);

      const resolvedAccountId =
        selectedAccountId ||
        activeAccountId.current ||
        resolvedAccounts[0]?.id ||
        "";

      if (!resolvedAccountId) {
        setAccountId("");
        setDashboard(emptyDashboard);
        setCostTrend([]);
        setSelectedPeriodCost(0);
        setCostForecast(emptyCostForecast);
        setResources([]);
        setRecs([]);
        setSelectedResource(null);
        setSelectedResourceMetrics([]);
        return;
      }

      if (activeAccountId.current !== resolvedAccountId) {
        activeAccountId.current = resolvedAccountId;
        setAccountId(resolvedAccountId);
      }

      const [dashboardData, costsData, costSummaryData, resourcesData, recommendationsData] = await Promise.all([
        api.getDashboard(resolvedAccountId),
        api.getCosts(resolvedAccountId),
        api.getCostSummary(resolvedAccountId),
        api.getResources(resolvedAccountId),
        api.getRecommendations(resolvedAccountId),
      ]);
      if (!isCurrentRequest()) return;

      const rawResources = Array.isArray(resourcesData) ? resourcesData : [];
      const rawCosts = Array.isArray(costsData) ? costsData : [];

      const resourceCosts = new Map();
      rawCosts.forEach((cost) => {
        if (!cost.resourceId) return;
        resourceCosts.set(
          cost.resourceId,
          (resourceCosts.get(cost.resourceId) || 0) + Number(cost.unblendedCost || 0)
        );
      });

      const mappedResources = await Promise.all(
        rawResources.map(async (resource) => {
          let metrics = [];
          if (resource.resourceType === "INSTANCE") {
            try {
              metrics = await api.getResourceMetrics(resource.id);
            } catch {
              metrics = [];
            }
          }
          return mapResource(
            resource,
            Array.isArray(metrics) ? metrics : [],
            resourceCosts.get(resource.id) || 0
          );
        })
      );
      if (!isCurrentRequest()) return;

      const resourceById = new Map(mappedResources.map((r) => [r.id, r]));

      const rawRecommendations = Array.isArray(recommendationsData)
        ? recommendationsData
        : [];

      const mappedRecommendations = await Promise.all(
        rawRecommendations.map(async (recommendation) => {
          let evidence = [];
          try {
            evidence = await api.getRecommendationEvidence(recommendation.id);
          } catch {
            evidence = [];
          }

          return mapRecommendation(
            recommendation,
            resourceById,
            Array.isArray(evidence) ? evidence : []
          );
        })
      );
      if (!isCurrentRequest()) return;

      setDashboard({
        ...emptyDashboard,
        ...(dashboardData || {}),
        ...(costSummaryData || {}),
      });
      setResources(mappedResources);
      setRecs(mappedRecommendations);

      // Audit/Terraform are intentionally empty until their backend APIs exist.
      setAudit([]);
      setTfItems([]);
    } catch (err) {
      if (isCurrentRequest()) {
        console.error(err);
      }
      if (isCurrentRequest() && err.status !== 401) {
        setErrorStatus(err.status || null);
        setError(requestErrorMessage(err, "Could not load CostPilot data."));
      }
    } finally {
      if (isCurrentRequest()) setLoading(false);
    }
  };

  const loadRegionConfigurations = async (selectedAccountId = accountId) => {
    const requestId = ++regionRequestSequence.current;
    const isCurrentRequest = () => requestId === regionRequestSequence.current
      && activeAccountId.current === selectedAccountId;
    if (!selectedAccountId) {
      setRegionConfigurations([]);
      setRegionConfigurationsError("");
      setRegionConfigurationsLoading(false);
      return [];
    }

    setRegionConfigurationsLoading(true);
    setRegionConfigurationsError("");
    try {
      const data = await api.getRegions(selectedAccountId);
      if (!isCurrentRequest()) return null;
      const resolvedRegions = Array.isArray(data) ? data : [];
      setRegionConfigurations(resolvedRegions);
      if (region !== "All regions"
          && !resolvedRegions.some((item) => item.enabled && item.code === region)) {
        setRegion("All regions");
      }
      return resolvedRegions;
    } catch (err) {
      if (!isCurrentRequest()) return null;
      setRegionConfigurations([]);
      setRegionConfigurationsError(
        requestErrorMessage(err, "Could not load regions for this AWS account.")
      );
      return null;
    } finally {
      if (isCurrentRequest()) setRegionConfigurationsLoading(false);
    }
  };
  const getDaysFromPeriod = (selectedPeriod) => {
  switch (selectedPeriod) {
    case "Last 7 days":
      return 7;
    case "Last 90 days":
      return 90;
    case "Current month":
      return 0;
    case "Last 30 days":
    default:
      return 30;
  }
};
const loadCostTrend = async (days = costTrendDays, selectedAccountId = accountId) => {
  const requestId = ++costTrendRequestSequence.current;
  const isCurrentRequest = () => requestId === costTrendRequestSequence.current;
  if (!selectedAccountId) {
    setCostTrend([]);
    setCostTrendLoading(false);
    return;
  }
  setCostTrendLoading(true);

  try {
    const currentMonth = days === 0;

    const data = await api.getCostTrend(selectedAccountId, days, currentMonth);
    if (!isCurrentRequest()) return;

    const normalizedData = Array.isArray(data)
      ? data.map((item) => ({
          date: item.date,
          month: item.date,
          actual: Number(item.totalCost || 0),
          currency: item.currency || null,
        }))
      : [];

    setCostTrend(normalizedData);
  } catch (err) {
    if (!isCurrentRequest()) return;
    console.error("Failed to load cost trend:", err);
    setCostTrend([]);
    showToast(requestErrorMessage(err, "Could not load cost trend."));
  } finally {
    if (isCurrentRequest()) setCostTrendLoading(false);
  }
};
const loadSelectedPeriodCost = async (days = costTrendDays, selectedAccountId = accountId) => {
  const requestId = ++selectedCostRequestSequence.current;
  const isCurrentRequest = () => requestId === selectedCostRequestSequence.current;
  if (!selectedAccountId) {
    setSelectedPeriodCost(0);
    setCostLoading(false);
    return;
  }
  setCostLoading(true);

  try {
    let data;

    if (days === 0) {
      data = await api.getMonthlyUsage(selectedAccountId);
    } else {
      data = await api.getGrossUsage(selectedAccountId, days);
    }

    if (!isCurrentRequest()) return;
    setSelectedPeriodCost(Number(data?.amount ?? 0));
  } catch (err) {
    if (!isCurrentRequest()) return;
    console.error("Failed to load selected-period AWS cost:", err);
    showToast(requestErrorMessage(err, "Could not load AWS cost."));
  } finally {
    if (isCurrentRequest()) setCostLoading(false);
  }
};
const loadCostForecast = async (selectedAccountId = accountId) => {
  const requestId = ++forecastRequestSequence.current;
  const isCurrentRequest = () => requestId === forecastRequestSequence.current;
  if (!selectedAccountId) {
    setCostForecast(emptyCostForecast);
    setForecastLoading(false);
    return;
  }

  setForecastLoading(true);

  try {
    const data = await api.getCostForecast(selectedAccountId);
    if (!isCurrentRequest()) return;

    setCostForecast({
      actualMonthToDateCost: Number(data.actualMonthToDateCost || 0),
      remainingForecast: Number(data.remainingForecast || 0),
      forecastedMonthEndCost: Number(data.forecastedMonthEndCost || 0),
      currency: data.currency || null,
    });
  } catch (err) {
    if (!isCurrentRequest()) return;
    console.error("Failed to load AWS forecast:", err);
    setCostForecast(emptyCostForecast);
    showToast(requestErrorMessage(err, "Could not load AWS forecast."));
  } finally {
    if (isCurrentRequest()) setForecastLoading(false);
  }
};

  const handleRegionDiscovery = async () => {
    if (!accountId) return;
    const selectedAccountId = accountId;
    const requestId = ++regionDiscoverySequence.current;
    setRegionDiscoveryLoading(true);
    setRegionConfigurationsError("");
    try {
      const result = await api.syncRegions(selectedAccountId);
      if (activeAccountId.current !== selectedAccountId
          || requestId !== regionDiscoverySequence.current) return;
      const configurations = await loadRegionConfigurations(selectedAccountId);
      if (configurations !== null
          && activeAccountId.current === selectedAccountId
          && requestId === regionDiscoverySequence.current) {
        showToast(result || "AWS regions discovered.");
      }
    } catch (err) {
      if (activeAccountId.current === selectedAccountId
          && requestId === regionDiscoverySequence.current) {
        setRegionConfigurationsError(
          requestErrorMessage(err, "Could not discover AWS regions for this account.")
        );
      }
    } finally {
      if (activeAccountId.current === selectedAccountId
          && requestId === regionDiscoverySequence.current) {
        setRegionDiscoveryLoading(false);
      }
    }
  };

  const handleRegionToggle = async (item, enabled) => {
    if (!accountId || regionUpdatingCode) return;
    const selectedAccountId = accountId;
    const requestId = ++regionUpdateSequence.current;
    const isCurrentRequest = () => activeAccountId.current === selectedAccountId
      && regionUpdateSequence.current === requestId;
    setRegionUpdatingCode(item.code);
    setRegionConfigurationsError("");
    try {
      const updated = await api.updateRegion(selectedAccountId, item.code, enabled);
      if (!isCurrentRequest()) return;
      setRegionConfigurations((current) => current.map((configuredRegion) =>
        configuredRegion.code === updated.code ? updated : configuredRegion
      ));
      if (!enabled && region === item.code) setRegion("All regions");
    } catch (err) {
      if (isCurrentRequest()) {
        setRegionConfigurationsError(
          requestErrorMessage(err, "Could not update this account’s region configuration.")
        );
      }
    } finally {
      if (isCurrentRequest()) setRegionUpdatingCode("");
    }
  };

  useEffect(() => {
    loadData();
  }, []);
  useEffect(() => {
    loadRegionConfigurations(accountId);
  }, [accountId]);
  useEffect(() => {
    loadCostForecast(accountId);
  }, [accountId]);

  useEffect(() => {
    const days = getDaysFromPeriod(period);

    setCostTrendDays(days);

    loadCostTrend(days, accountId);
    loadSelectedPeriodCost(days, accountId);
  }, [period, accountId]);

  const handleAccountChange = async (nextAccountId) => {
    if (!nextAccountId || nextAccountId === activeAccountId.current) return;
    activeAccountId.current = nextAccountId;
    costTrendRequestSequence.current++;
    selectedCostRequestSequence.current++;
    forecastRequestSequence.current++;
    dashboardRequestSequence.current++;
    setAccountId(nextAccountId);
    setPage("Dashboard");
    setLoading(true);
    setError("");
    setErrorStatus(null);
    setDashboard(emptyDashboard);
    setCostTrend([]);
    setSelectedPeriodCost(0);
    setCostForecast(emptyCostForecast);
    setResources([]);
    setRecs([]);
    setSelectedResource(null);
    setSelectedResourceMetrics([]);
    resourceDetailRequestSequence.current++;
    regionRequestSequence.current++;
    regionDiscoverySequence.current++;
    regionUpdateSequence.current++;
    setRegionConfigurations([]);
    setRegionConfigurationsError("");
    setRegionConfigurationsLoading(false);
    setRegionDiscoveryLoading(false);
    setRegionUpdatingCode("");
    setRegion("All regions");
    await loadData(nextAccountId);
  };

  const handleSync = async () => {
    if (!accountId) {
      showToast("Create/select an AWS account in CostPilot first.");
      return;
    }

    setSyncing(true);
    const syncingAccountId = accountId;
    const regionSyncRequestId = ++regionDiscoverySequence.current;
    setRegionDiscoveryLoading(true);
    try {
      await api.syncRegions(syncingAccountId);
      if (activeAccountId.current !== syncingAccountId
          || regionSyncRequestId !== regionDiscoverySequence.current) return;
      await loadRegionConfigurations(syncingAccountId);
      if (activeAccountId.current !== syncingAccountId) return;
      if (regionSyncRequestId === regionDiscoverySequence.current) {
        setRegionDiscoveryLoading(false);
      }
      const result = await api.syncAccount(syncingAccountId);
      if (activeAccountId.current === syncingAccountId) {
        showToast(result || "AWS synchronization completed.");
        await loadData(syncingAccountId);
      }
    } catch (err) {
      console.error(err);
      if (activeAccountId.current === syncingAccountId) {
        showToast(requestErrorMessage(err, "AWS synchronization failed."));
      }
    } finally {
      setSyncing(false);
      if (activeAccountId.current === syncingAccountId
          && regionSyncRequestId === regionDiscoverySequence.current) {
        setRegionDiscoveryLoading(false);
      }
    }
  };

  const handleGenerateRecommendations = async () => {
    if (!accountId) {
      showToast("No AWS account is selected.");
      return;
    }

    const generatingAccountId = accountId;
    try {
      const result = await api.generateRecommendations(generatingAccountId);
      if (activeAccountId.current === generatingAccountId) {
        showToast(result || "Recommendation generation completed.");
        await loadData(generatingAccountId);
      }
    } catch (err) {
      console.error(err);
      if (activeAccountId.current === generatingAccountId) {
        showToast(requestErrorMessage(err, "Recommendation generation failed."));
      }
    }
  };

  const openResource = async (resource) => {
    const requestId = ++resourceDetailRequestSequence.current;
    const selectedAccountId = accountId;
    setSelectedResourceMetrics([]);

    try {
      const metrics = await api.getResourceMetrics(resource.id);
      if (requestId !== resourceDetailRequestSequence.current
          || activeAccountId.current !== selectedAccountId) return;
      setSelectedResource(resource);
      setSelectedResourceMetrics(Array.isArray(metrics) ? metrics : []);
    } catch (err) {
      if (requestId !== resourceDetailRequestSequence.current
          || activeAccountId.current !== selectedAccountId) return;
      setSelectedResource(resource);
      console.error(err);
      showToast(requestErrorMessage(err, "Could not load resource metrics."));
    }

    if (requestId !== resourceDetailRequestSequence.current
        || activeAccountId.current !== selectedAccountId) return;
    navigate("Resource Detail");
  };

  const handleReviewRecommendation = (recommendation) => {
    setDrawerRec(recommendation);
  };

  const handleUnsupportedAction = (message) => {
    showToast(message);
    setDrawerRec(null);
  };

  const badges = {
    Recommendations: recs.length,
    Approvals: recs.length,
    "Terraform Center": tfItems.filter((t) => t.stage === "pending").length,
  };

  const selectedAccount = accounts.find((account) => account.id === accountId);
  const accountOptions = accounts.map((account) => ({
    value: account.id,
    label: account.name || account.accountId,
  }));

  const currency = dashboard.currency;

  return (
    <div className="app-shell">
      <Sidebar
        page={page}
        navigate={navigate}
        mobileOpen={mobileOpen}
        closeMobile={() => setMobileOpen(false)}
        badges={badges}
      />

      <div className="main-shell">
        <Topbar
          onMenu={() => setMobileOpen(true)}
          onChat={() => setChatOpen(true)}
          account={accountId}
          setAccount={handleAccountChange}
          accountOptions={accountOptions}
          accountLabel={selectedAccount?.name || selectedAccount?.accountId || "No account"}
          region={region}
          setRegion={setRegion}
          regions={regionConfigurations}
          regionsLoading={regionConfigurationsLoading}
          regionsError={regionConfigurationsError}
          regionSyncing={regionDiscoveryLoading}
          regionUpdatingCode={regionUpdatingCode}
          onSyncRegions={handleRegionDiscovery}
          onToggleRegion={handleRegionToggle}
          period={period}
          setPeriod={setPeriod}
          user={user}
          onLogout={onLogout}
          logoutLoading={logoutLoading}
          logoutError={logoutError}
        />

        <main className="page">
          {loading && (
            <div className="empty-state">
              <RefreshCw size={20} /> Loading CostPilot backend data…
            </div>
          )}

          {error && !loading && (
            <div className="approval-banner">
              <AlertTriangle size={20} />
              <div>
                <b>{errorStatus === 403 ? "Access denied" : errorStatus === 503 ? "CostPilot temporarily unavailable" : "Backend connection error"}</b>
                <span>{error}</span>
              </div>
              <button className="secondary-btn" onClick={() => loadData(accountId)}>
                <RefreshCw size={15} /> Retry
              </button>
            </div>
          )}

          {!loading && page === "Dashboard" && (
            <Dashboard
              recs={recs}
              tfItems={tfItems}
              audit={audit}
              dashboard={dashboard}
              costForecast={costForecast}
              forecastLoading={forecastLoading}
              selectedPeriodCost={selectedPeriodCost}
              currency={currency}
              navigate={navigate}
              openRec={handleReviewRecommendation}
              costTrend={costTrend}
              costTrendDays={costTrendDays}
              setCostTrendDays={setCostTrendDays}
              costTrendLoading={costTrendLoading}
            />
          )}

          {!loading && page === "Recommendations" && (
            <Recommendations
              recs={recs}
              currency={currency}
              openRec={handleReviewRecommendation}
            />
          )}

          {!loading && page === "Resources" && (
            <Resources
              resources={resources}
              navigate={navigate}
              openResource={openResource}
              onSync={handleSync}
              syncing={syncing}
              currency={currency}
            />
          )}

          {!loading && page === "Resource Detail" && (
            <ResourceDetail
              resource={selectedResource}
              metrics={selectedResourceMetrics}
              navigate={navigate}
              currency={currency}
              onGenerate={() =>
                handleUnsupportedAction(
                  "Terraform generation is not connected yet. The backend Terraform job API is the next execution layer."
                )
              }
            />
          )}

          {!loading && page === "Terraform Center" && (
            <TerraformCenter
              items={tfItems}
              onApply={() =>
                handleUnsupportedAction(
                  "Terraform apply is not connected yet. No frontend action is pretending to modify AWS."
                )
              }
            />
          )}

          {!loading && page === "Agent Activity" && (
            <AgentActivity accountId={accountId} />
          )}

          {!loading && page === "Approvals" && (
            <Approvals
              recs={recs}
              currency={currency}
              openRec={handleReviewRecommendation}
            />
          )}

          {!loading && page === "Forecast" && (
            <Forecast
              dashboard={dashboard}
              currency={currency}
              costForecast={costForecast}
              forecastLoading={forecastLoading}
            />
          )}

          {!loading && page === "Audit Log" && (
            <AuditLog rows={audit} />
          )}

          {!loading && page === "Dashboard" && !error && (
            <div className="page-tools">
              <button className="secondary-btn" onClick={handleSync} disabled={syncing}>
                <RefreshCw size={15} /> {syncing ? "Syncing AWS…" : "Sync AWS"}
              </button>
              <button className="secondary-btn" onClick={handleGenerateRecommendations} disabled={!accountId}>
                <BrainCircuit size={15} /> Generate recommendations
              </button>
            </div>
          )}
        </main>
      </div>

      <button className="copilot-fab" onClick={() => setChatOpen(true)}>
        <Sparkles size={17} /> Ask FinOps Agent
      </button>

      {chatOpen && <Chat close={() => setChatOpen(false)} accountId={accountId} />}

      {drawerRec && (
        <RecommendationDrawer
          key={drawerRec.backendId || drawerRec.id}
          rec={drawerRec}
          accountId={accountId}
          currency={currency}
          close={() => setDrawerRec(null)}
          onApprove={() =>
            handleUnsupportedAction(
              "Approval is currently read-only. The Spring Boot approval/action endpoints are not implemented yet."
            )
          }
          onReject={() =>
            handleUnsupportedAction(
              "Rejection is currently read-only. The Spring Boot approval/action endpoints are not implemented yet."
            )
          }
        />
      )}

      <Toast message={toast} />
    </div>
  );
}

createRoot(document.getElementById("root")).render(<AuthenticatedRoot />);
