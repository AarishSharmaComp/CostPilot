import React, { useEffect, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import {
  Activity, AlertTriangle, ArrowDownRight, ArrowUpRight, Bot, Bell,
  BrainCircuit, Check, ChevronDown, ChevronRight, ChevronLeft, CircleDollarSign,
  Database, FileCode2, HardDrive, LayoutDashboard, ListChecks, Mail, Menu,
  RefreshCw, Search, Send, Server, ShieldCheck, Sparkles, Terminal, UserRound,
  Eye, EyeOff, LogOut, Plus, X, Zap, TrendingDown, TrendingUp
} from "lucide-react";
import {
  AreaChart, Area, LineChart, Line, CartesianGrid,
  ResponsiveContainer, Tooltip, XAxis, YAxis
} from "recharts";
import "./styles.css";
import { api } from "./api.js";

const FIXED_EMAIL_RECIPIENT = "campusconnektt@gmail.com";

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
  if (error?.status === 503) {
    if (error.code === "resize_request_failed" && error.message) return error.message;
    return "CostPilot is temporarily unavailable. Please try again shortly.";
  }
  if (error?.status === 0) return "Could not connect to the CostPilot backend.";
  return error?.message || fallback;
}

function money(n, currency) {
  return formatMoneyValue(n, currency);
}

function mapResource(resource, metrics = [], resourceCost = null) {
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
    cost: resourceCost == null || !Number.isFinite(Number(resourceCost))
      ? null
      : Number(resourceCost),
    status: resource.status || "unknown",
    instance: resource.instanceType || resource.resourceType || "—",
    terraform: Boolean(resource.terraformManaged),
    terraformAddress: resource.terraformAddress,
    launchTime: resource.launchTime,
    raw: resource,
  };
}

function mapRecommendation(recommendation, resourceById, evidence = [], fallbackCurrency = null, executionAction = null) {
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
  const memoryEvidence = evidence.find(
    (item) => item.evidenceType === "MEMORY_UTILIZATION" || item.metricName === "mem_used_percent"
  );
  const cpuMetadata = parseJson(cpuEvidence?.metadata, {});
  const memoryMetadata = parseJson(memoryEvidence?.metadata, {});

  const cpu = cpuEvidence?.metricValue == null
    ? null
    : Number(cpuEvidence.metricValue);

  const savings = Number(recommendation.estimatedMonthlySavings || 0);
  const currentCost = Number(recommendation.currentMonthlyCost || 0);
  const newCost = Number(recommendation.estimatedMonthlyCost || 0);
  const hasPriceEstimate = Boolean(
    recommended.instanceType && recommended.pricingCurrency && savings > 0
  );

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
    cpuP99: Number(cpuMetadata.p99 ?? cpuEvidence?.metricValue ?? 0),
    cpuCoverage: Number(cpuMetadata.coveragePercent ?? 0),
    memoryP95: memoryEvidence?.metricValue == null ? null : Number(memoryEvidence.metricValue),
    memoryP99: Number(memoryMetadata.p99 ?? 0),
    memoryCoverage: Number(memoryMetadata.coveragePercent ?? 0),
    network: null,
    observationWindow: cpuEvidence?.observationStart
      ? `${new Date(cpuEvidence.observationStart).toLocaleString()} → ${new Date(cpuEvidence.observationEnd).toLocaleString()}`
      : "Backend evidence available",
    currentCost,
    newCost,
    annualSavings: Number(recommendation.estimatedAnnualSavings || 0),
    currency: recommended.pricingCurrency || current.pricingCurrency || fallbackCurrency || "USD",
    hasPriceEstimate,
    pricingSource: recommended.pricingSource || "",
    pricingBasis: recommended.pricingBasis || current.pricingBasis || "",
    hoursPerMonth: Number(recommended.hoursPerMonth || 0),
    currentPriceEffectiveDate: current.currentPriceEffectiveDate || "",
    recommendedPriceEffectiveDate: recommended.recommendedPriceEffectiveDate || "",
    currentPricingFetchedAt: current.pricingFetchedAt || "",
    pricingFetchedAt: recommended.pricingFetchedAt || "",
    excludedFromEstimate: Array.isArray(recommended.excludedFromEstimate)
      ? recommended.excludedFromEstimate
      : [],
    projectedCpuP95: recommended.projectedCpuP95Percent ?? null,
    projectedCpuP99: recommended.projectedCpuP99Percent ?? null,
    projectedMemoryP95: recommended.projectedMemoryP95Percent ?? null,
    projectedMemoryP99: recommended.projectedMemoryP99Percent ?? null,
    confidence: Math.round(Number(recommendation.confidenceScore || 0) * 100),
    env: recommendation.environment || resource?.env || "Unknown",
    terraform: Boolean(recommendation.terraformManaged),
    prodDep: Boolean(recommendation.productionDependency),
    reasoning:
      recommendation.reasoning ||
      recommendation.description ||
      "No reasoning was returned by the backend.",
    status: String(recommendation.status || "PENDING").toUpperCase() === "PENDING"
      && recommendation.recommendationType === "RIGHTSIZE_EC2"
      && (!recommended.instanceType || savings <= 0)
      ? "NEEDS_REGENERATION"
      : recommendation.status || "PENDING",
    executionAction,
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
    actual: Number(item.totalCost ?? item.actual ?? 0),
    optimized: Number(item.totalCost ?? item.actual ?? 0),
    forecast: null,
    currency: item.currency || null,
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

function RecommendationDrawer({ rec, close, currency, accountId, onActionChanged }) {
  const [reviewLoading, setReviewLoading] = useState(false);
  const [reviewResult, setReviewResult] = useState(null);
  const [reviewError, setReviewError] = useState("");
  const [resizeAction, setResizeAction] = useState(rec?.executionAction || null);
  const [decisionLoading, setDecisionLoading] = useState(false);
  const [confirmImpact, setConfirmImpact] = useState(false);
  const [decisionNote, setDecisionNote] = useState("");
  const [decisionError, setDecisionError] = useState("");

  useEffect(() => {
    setResizeAction(rec?.executionAction || null);
    setConfirmImpact(false);
    setDecisionNote("");
    setDecisionError("");
  }, [rec?.backendId, rec?.executionAction?.updatedAt]);

  useEffect(() => {
    const actionStatus = String(resizeAction?.status || "").toUpperCase();
    const terminal = ["REJECTED", "SUCCEEDED", "FAILED"].includes(actionStatus);
    if (!rec?.backendId || !resizeAction || terminal) return undefined;

    const pollAction = async () => {
      try {
        const latest = await api.getRecommendationAction(rec.backendId);
        setResizeAction(latest);
        onActionChanged?.(rec.backendId, latest);
      } catch (error) {
        if (error.status !== 404) {
          setDecisionError(requestErrorMessage(error, "Could not refresh resize progress."));
        }
      }
    };
    const timer = setInterval(pollAction, 3000);
    return () => clearInterval(timer);
  }, [rec?.backendId, resizeAction?.status, resizeAction?.id, onActionChanged]);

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

  const approve = async () => {
    if (!rec.backendId || !confirmImpact || decisionLoading) return;
    setDecisionLoading(true);
    setDecisionError("");
    try {
      const action = await api.approveRecommendation(rec.backendId, true, decisionNote);
      setResizeAction(action);
      onActionChanged?.(rec.backendId, action);
    } catch (error) {
      setDecisionError(requestErrorMessage(error, "Could not approve this resize."));
    } finally {
      setDecisionLoading(false);
    }
  };

  const reject = async () => {
    if (!rec.backendId || decisionLoading) return;
    setDecisionLoading(true);
    setDecisionError("");
    try {
      const action = await api.rejectRecommendation(rec.backendId, decisionNote);
      setResizeAction(action);
      onActionChanged?.(rec.backendId, action);
    } catch (error) {
      setDecisionError(requestErrorMessage(error, "Could not reject this recommendation."));
    } finally {
      setDecisionLoading(false);
    }
  };

  const normalizedStatus = String(rec.status || "PENDING").toUpperCase();
  const canDecide = normalizedStatus === "PENDING"
    && rec.recommendationType === "RIGHTSIZE_EC2"
    && rec.hasPriceEstimate;
  const actionStatus = String(resizeAction?.status || "").toUpperCase();
  const actionStatusLabel = actionStatus.replaceAll("_", " ");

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

        <div className="drawer-status">
          <span>Recommendation status</span>
          <b>{String(rec.status || "PENDING").replaceAll("_", " ")}</b>
        </div>

        <h3 className="drawer-subhead">Evidence</h3>
        {rec.cpu !== null && (
          <div className="evidence">
            <div><span>CPU p95 / p99</span><b>{rec.cpu}% / {rec.cpuP99}%</b></div>
            <div className="bar"><span style={{ width: `${Math.min(rec.cpu * 2, 100)}%` }} /></div>
            <small>{rec.cpuCoverage.toFixed(1)}% coverage over the observation window</small>
          </div>
        )}
        {rec.memoryP95 !== null && (
          <div className="evidence">
            <div><span>Memory p95 / p99</span><b>{rec.memoryP95}% / {rec.memoryP99}%</b></div>
            <div className="bar"><span style={{ width: `${Math.min(rec.memoryP95 * 2, 100)}%` }} /></div>
            <small>{rec.memoryCoverage.toFixed(1)}% coverage over the observation window</small>
          </div>
        )}
        {rec.network !== null && (
          <div className="evidence">
            <div><span>Network</span><b>{rec.network} MB/s</b></div>
            <div className="bar"><span style={{ width: `${Math.min(rec.network * 30, 100)}%` }} /></div>
          </div>
        )}
        <div className="evidence">
          <div><span>Observation window</span><b>{rec.observationWindow}</b></div>
        </div>

        <div className="drawer-cost">
          <div><span>Current {rec.from}</span><b>{rec.hasPriceEstimate ? `${money(rec.currentCost, rec.currency)}/mo` : "Estimate unavailable"}</b></div>
          <div><span>Target {rec.to}</span><b>{rec.hasPriceEstimate ? `${money(rec.newCost, rec.currency)}/mo` : "Estimate unavailable"}</b></div>
          <div className="save"><span>Estimated savings</span><b>{rec.hasPriceEstimate ? `${money(rec.savings, rec.currency)}/mo` : "Unavailable"}</b></div>
          {rec.hasPriceEstimate && <div><span>Annualized savings</span><b>{money(rec.annualSavings, rec.currency)}/yr</b></div>}
        </div>

        {rec.hasPriceEstimate && (
          <div className="pricing-assumptions">
            <h3 className="drawer-subhead">Pricing assumptions</h3>
            <p>{rec.pricingSource} · {rec.pricingBasis} · {rec.hoursPerMonth} hours per month. Current price effective {rec.currentPriceEffectiveDate || "date unavailable"}; target price effective {rec.recommendedPriceEffectiveDate || "date unavailable"}. Current quote fetched {rec.currentPricingFetchedAt ? new Date(rec.currentPricingFetchedAt).toLocaleString() : "time unavailable"}; target quote fetched {rec.pricingFetchedAt ? new Date(rec.pricingFetchedAt).toLocaleString() : "time unavailable"}.</p>
            <p>These are public list-price estimates. Your AWS bill can differ because of commitments, credits, tax, storage, and data transfer.</p>
            {rec.excludedFromEstimate.length > 0 && (
              <details>
                <summary>What this estimate excludes</summary>
                <ul>{rec.excludedFromEstimate.map((item) => <li key={item}>{item}</li>)}</ul>
              </details>
            )}
          </div>
        )}

        <h3 className="drawer-subhead">Why this was recommended</h3>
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

        <section className="resize-workflow" aria-live="polite">
          <h3 className="drawer-subhead">Approval and resize</h3>
          {resizeAction && (
            <div className={`resize-progress ${actionStatus.toLowerCase()}`}>
              <div className="resize-progress-head">
                <b>{actionStatusLabel}</b>
                {resizeAction.updatedAt && <small>{new Date(resizeAction.updatedAt).toLocaleString()}</small>}
              </div>
              <p>{resizeAction.message || "CostPilot recorded this decision."}</p>
              <small>Decision by {resizeAction.decidedBy || "admin"}{resizeAction.regionCode ? ` · ${resizeAction.regionCode}` : ""}</small>
            </div>
          )}
          {canDecide && !resizeAction && (
            <>
              <div className="resize-impact-note">
                <b>This will stop and restart the instance.</b>
                <span>Expect downtime. If it uses an automatically assigned public IPv4 address, that address may change. CostPilot rechecks the instance and metrics before making AWS changes.</span>
              </div>
              <label className="resize-confirm">
                <input
                  type="checkbox"
                  checked={confirmImpact}
                  onChange={(event) => setConfirmImpact(event.target.checked)}
                  disabled={decisionLoading}
                />
                <span>I verified this is a non-production instance and accept the downtime and possible public IP change.</span>
              </label>
              <label className="resize-note-label" htmlFor="resize-decision-note">Decision note (optional)</label>
              <textarea
                id="resize-decision-note"
                className="resize-decision-note"
                value={decisionNote}
                onChange={(event) => setDecisionNote(event.target.value)}
                maxLength={1000}
                rows={2}
                disabled={decisionLoading}
              />
              <div className="resize-decision-buttons">
                <button className="primary-btn" type="button" onClick={approve} disabled={!confirmImpact || decisionLoading}>
                  {decisionLoading ? "Submitting…" : "Approve & resize"}
                </button>
                <button className="secondary-btn" type="button" onClick={reject} disabled={decisionLoading}>
                  Reject
                </button>
              </div>
            </>
          )}
          {!canDecide && !resizeAction && normalizedStatus === "NEEDS_REGENERATION" && (
            <p className="resize-muted">Refresh metrics and generate a complete recommendation before deciding.</p>
          )}
          {decisionError && <p className="resize-error" role="alert">{decisionError}</p>}
        </section>

        <div className="drawer-actions">
          <p>A saved recommendation only changes AWS after an admin explicitly approves it above.</p>
          <button className="secondary-btn" onClick={close}>Close</button>
        </div>
      </aside>
    </div>
  );
}

/* =====================================================================
   PAGES
===================================================================== */

function Dashboard({
  accountId,
  recs,
  tfItems,
  audit,
  dashboard,
  costForecast,
  forecastLoading,
  currency,
  period,
  navigate,
  openRec,
  costTrend,
  costTrendLoading,
}) {
  const total = Number(dashboard.resourceCount || 0);
  const pricedRecommendations = recs.filter((recommendation) => recommendation.hasPriceEstimate);
  const potentialSavings = pricedRecommendations.reduce((sum, recommendation) => sum + recommendation.savings, 0);
  const savingsCurrency = pricedRecommendations[0]?.currency || "USD";
  const realizedSavings = Number(dashboard.realizedSavings || 0);
  const normalizedCostTrend = normalizeTrend(costTrend);
  const currentMonthSpend = Math.max(
    0,
    Number(costForecast?.actualMonthToDateCost || 0)
  );
  const selectedRangeSpend = normalizedCostTrend.reduce(
    (sum, item) => sum + Math.max(0, Number(item.actual || 0)),
    0
  );
  const isCurrentMonthPeriod = period === "Current month";
  const spendCurrency = isCurrentMonthPeriod
    ? costForecast?.currency || currency
    : normalizedCostTrend.find((item) => item.currency)?.currency || currency;
  const selectedSpend = isCurrentMonthPeriod ? currentMonthSpend : selectedRangeSpend;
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
          label={isCurrentMonthPeriod ? "Current month spend" : `${period} spend`}
          value={(isCurrentMonthPeriod ? forecastLoading : costTrendLoading)
            ? "Loading..."
            : isCurrentMonthPeriod && !costForecast?.currency
              ? "Unavailable"
              : money(selectedSpend, spendCurrency)}
          note={isCurrentMonthPeriod
            ? "AWS Cost Explorer month-to-date actuals"
            : "Positive Usage charges from synced Cost Explorer data"}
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
          value={money(potentialSavings, savingsCurrency)}
          note="public list-price estimates"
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

      <AccountEmailPanel accountId={accountId} />

      <div className="grid-2 main-chart-row">
        <Panel title={`Cost trend · ${period}`}>
          <div className="chart-legend">
            <span><i className="dot actual" />Actual</span>
          </div>
          <div className="chart">
            {costTrendLoading ? (
              <div className="empty-inline" role="status">Loading {period.toLowerCase()} cost data…</div>
            ) : normalizedCostTrend.length === 0 ? (
              <div className="empty-inline">No cost trend data is available for this period.</div>
            ) : (
              <ResponsiveContainer width="100%" height={230}>
                <AreaChart data={normalizedCostTrend}>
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
                    formatter={(value) => money(value, spendCurrency)}
                  />
                  <Area type="monotone" dataKey="actual" stroke="#3fc1f0" fill="url(#costFill)" strokeWidth={2.5} />
                </AreaChart>
              </ResponsiveContainer>
            )}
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
                <strong>{r.hasPriceEstimate ? money(r.savings, r.currency) : "No estimate"}<small>{r.hasPriceEstimate ? "/mo" : ""}</small></strong>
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

function AccountEmailPanel({ accountId }) {
  const [sections, setSections] = useState(["SPEND", "RESOURCES", "RECOMMENDATIONS"]);
  const [instructions, setInstructions] = useState("");
  const [sending, setSending] = useState(false);
  const [error, setError] = useState("");
  const [sent, setSent] = useState(null);

  useEffect(() => {
    setSent(null);
    setError("");
  }, [accountId]);

  const toggleSection = (section) => {
    setSections((current) => current.includes(section)
      ? current.filter((value) => value !== section)
      : [...current, section]);
  };

  const send = async (event) => {
    event.preventDefault();
    if (!accountId || sections.length === 0 || sending) return;
    setSending(true);
    setError("");
    setSent(null);
    try {
      const result = await api.sendAccountEmail(accountId, sections, instructions.trim());
      setSent(result);
    } catch (sendError) {
      setError(sendError.status === 502 || sendError.status === 503
        ? sendError.message || "Resend could not send the email. Check its API key and verified sender address."
        : requestErrorMessage(sendError, "Could not send the account email."));
    } finally {
      setSending(false);
    }
  };

  return (
    <Panel title="Email account update" action={<span className="email-provider"><Mail size={13} /> RESEND</span>}>
      <p className="email-intro">
        Send a current CostPilot snapshot through Resend. With its built-in test sender, the recipient must be the email address on your Resend account. Sending to others requires a verified domain.
      </p>
      <form className="account-email-form" onSubmit={send}>
        <div className="email-fixed-recipient">
          <span>Fixed recipient</span>
          <strong>{FIXED_EMAIL_RECIPIENT}</strong>
          <small>This address is locked.</small>
        </div>
        <fieldset className="email-sections">
          <legend>Include in this email</legend>
          {[
            ["SPEND", "Current month spend"],
            ["RESOURCES", "Resource inventory"],
            ["RECOMMENDATIONS", "Recommendations and estimated savings"],
          ].map(([value, label]) => (
            <label key={value}>
              <input
                type="checkbox"
                checked={sections.includes(value)}
                onChange={() => toggleSection(value)}
                disabled={sending}
              />
              <span>{label}</span>
            </label>
          ))}
        </fieldset>
        <label className="email-recipient-label" htmlFor="account-email-instructions">Note to include <span>(optional)</span></label>
        <textarea
          id="account-email-instructions"
          value={instructions}
          onChange={(event) => setInstructions(event.target.value)}
          placeholder="Add a note such as: Please review the pending EC2 savings opportunities."
          maxLength={500}
          rows={2}
          disabled={sending}
        />
        <div className="email-form-footer">
          <small>Uses the latest data stored in CostPilot. Sync AWS first for a fresh account snapshot.</small>
          <button className="primary-btn" type="submit" disabled={!accountId || sections.length === 0 || sending}>
            <Send size={14} /> {sending ? "Sending…" : "Send email now"}
          </button>
        </div>
        {error && <p className="account-email-error" role="alert">{error}</p>}
        {sent && <p className="account-email-success" role="status">Email sent to {sent.recipientEmail} through Resend.</p>}
      </form>
    </Panel>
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
        subtitle="Recommendations use recent CPU and memory evidence, compatible same-family targets, and public price assumptions."
      />
      <div className="opportunity-summary">
        <div>
          <small>Potential savings</small>
          <strong>
            {money(recs.reduce((a, r) => a + r.savings, 0), recs[0]?.currency || currency)}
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
              <strong>{r.hasPriceEstimate ? money(r.savings, r.currency) : "No estimate"}<small>{r.hasPriceEstimate ? "/mo" : ""}</small></strong>
            </div>
            <h3>{r.type} {r.type === "EBS" ? "unattached" : "optimization"}</h3>
            <p>{r.name} · {r.resource}</p>
            <div className="resource-change">
              <span>{r.from}</span><ChevronRight size={14} /><b>{r.to}</b>
            </div>
            <div className="rec-evidence">
              {r.cpu !== null && <span>CPU p95 {r.cpu}%</span>}
              {r.memoryP95 !== null && <span>Memory p95 {r.memoryP95}%</span>}
              <span>Coverage {Math.min(r.cpuCoverage, r.memoryCoverage).toFixed(1)}%</span>
              <span>Confidence {r.confidence}%</span>
            </div>
            <div className="rec-bottom">
              <span>{String(r.status || "PENDING").replaceAll("_", " ")} · Evidence and assumptions</span><ChevronRight size={15} />
            </div>
          </button>
        ))}
        {recs.length === 0 && (
          <div className="empty-state">
            <Check size={22} />
            No priced recommendations yet. Sync AWS data and ensure CPU plus CloudWatch Agent memory metrics are recent and at least 90% complete across the configured observation window. Missing, stale, or incomplete metrics are skipped.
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
        subtitle="A unified inventory of your AWS estate. Current Cost Explorer sync is account-level, so it does not assign cost to individual instances."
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
              <tr><th>Resource</th><th>Type</th><th>Region</th><th>Environment</th><th>Utilization</th><th>Linked cost</th><th>Status</th></tr>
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
                  <td>{r.cost == null ? "Not allocated" : money(r.cost, currency)}</td>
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

const activeResizeStatuses = new Set(["QUEUED", "PREFLIGHT", "STOPPING", "MODIFYING", "STARTING"]);

function ManualResizePanel({ resource, onResizeCompleted }) {
  const [options, setOptions] = useState(null);
  const [action, setAction] = useState(null);
  const [selectedType, setSelectedType] = useState("");
  const [confirmed, setConfirmed] = useState(false);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");
  const completionNotified = useRef(null);
  const pollInFlight = useRef(false);
  const optionsRefreshForAction = useRef(null);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError("");
    setOptions(null);
    setAction(null);
    setSelectedType("");
    setConfirmed(false);

    const initialize = async () => {
      let latest = null;
      try {
        latest = await api.getLatestManualResizeAction(resource.id);
        if (cancelled) return;
        if (latest) {
          setAction(latest);
          if (!activeResizeStatuses.has(String(latest.status || "").toUpperCase())) {
            completionNotified.current = latest.id;
          }
        }
      } catch (loadError) {
        if (cancelled) return;
        setError(requestErrorMessage(loadError, "Could not load the latest resize status."));
      }

      if (activeResizeStatuses.has(String(latest?.status || "").toUpperCase())) {
        setLoading(false);
        return;
      }
      try {
        const compatible = await api.getManualResizeOptions(resource.id);
        if (!cancelled) {
          setOptions(compatible);
          if (latest?.id) optionsRefreshForAction.current = latest.id;
        }
      } catch (optionError) {
        if (!cancelled) setError(requestErrorMessage(optionError, "Could not load compatible sizes."));
      } finally {
        if (!cancelled) setLoading(false);
      }
    };
    void initialize();

    return () => { cancelled = true; };
  }, [resource.id]);

  useEffect(() => {
    const actionId = action?.id;
    if (!actionId || !activeResizeStatuses.has(String(action.status || "").toUpperCase())) return undefined;
    const timer = window.setInterval(async () => {
      if (pollInFlight.current) return;
      pollInFlight.current = true;
      try {
        const latest = await api.getResizeAction(actionId);
        setAction(latest);
      } catch (pollError) {
        setError(requestErrorMessage(pollError, "Resize progress could not be refreshed."));
      } finally {
        pollInFlight.current = false;
      }
    }, 3000);
    return () => window.clearInterval(timer);
  }, [action?.id, action?.status]);

  useEffect(() => {
    const actionId = action?.id;
    const status = String(action?.status || "").toUpperCase();
    if (!actionId || activeResizeStatuses.has(status)
        || optionsRefreshForAction.current === actionId) return undefined;
    optionsRefreshForAction.current = actionId;
    let cancelled = false;
    api.getManualResizeOptions(resource.id)
      .then((compatible) => {
        if (!cancelled) {
          setOptions(compatible);
          setError("");
        }
      })
      .catch((optionError) => {
        if (!cancelled) setError(requestErrorMessage(optionError, "Could not refresh compatible sizes."));
      });
    return () => { cancelled = true; };
  }, [action?.id, action?.status, resource.id]);

  useEffect(() => {
    if (String(action?.status || "").toUpperCase() !== "SUCCEEDED"
        || completionNotified.current === action.id) return;
    completionNotified.current = action.id;
    setOptions((current) => current
      ? { ...current, currentInstanceType: action.targetInstanceType }
      : current);
    setSelectedType("");
    setConfirmed(false);
    onResizeCompleted(action.targetInstanceType);
  }, [action?.id, action?.status, action?.targetInstanceType, onResizeCompleted]);

  const queueResize = async () => {
    if (!selectedType || !confirmed || saving) return;
    setSaving(true);
    setError("");
    try {
      const queued = await api.queueManualResize(resource.id, selectedType, true);
      setAction(queued);
    } catch (queueError) {
      setError(requestErrorMessage(queueError, "The resize request could not be queued."));
    } finally {
      setSaving(false);
    }
  };

  const actionStatus = String(action?.status || "").toUpperCase();
  const inProgress = activeResizeStatuses.has(actionStatus);
  const selectedOption = options?.options?.find((option) => option.instanceType === selectedType);
  const sizeDirection = (option) => {
    const smaller = option.vcpus <= options.currentVcpus
      && option.memoryGiB <= options.currentMemoryGiB
      && (option.vcpus < options.currentVcpus || option.memoryGiB < options.currentMemoryGiB);
    const larger = option.vcpus >= options.currentVcpus
      && option.memoryGiB >= options.currentMemoryGiB
      && (option.vcpus > options.currentVcpus || option.memoryGiB > options.currentMemoryGiB);
    return smaller ? "Smaller" : larger ? "Larger" : "Different balance";
  };

  return (
    <Panel title="Manual EC2 sizing" action={<span className="resize-current">Current: {options?.currentInstanceType || resource.instance}</span>}>
      <p className="manual-resize-intro">
        Choose another size in the <b>{String(options?.currentInstanceType || resource.instance).split(".")[0]} family</b>.
        Both smaller and larger sizes are available when AWS confirms compatibility.
      </p>

      {action && (
        <div className={`resize-progress ${actionStatus.toLowerCase()}`} aria-live="polite">
          <div className="resize-progress-head">
            <b>{actionStatus.replaceAll("_", " ")}</b>
            <small>{action.currentInstanceType} → {action.targetInstanceType}</small>
          </div>
          <p>{action.message || "Resize request is being processed."}</p>
          {inProgress && <small>CostPilot is checking the instance, then it will stop, resize, and restart it.</small>}
        </div>
      )}

      {loading && <p className="resize-muted">Checking AWS for compatible sizes…</p>}
      {!loading && options && !options.options?.length && (
        <p className="resize-muted">AWS did not return another compatible size for this instance family in {options.regionCode}.</p>
      )}
      {!loading && options?.options?.length > 0 && (
        <div className="manual-resize-form">
          <label className="resize-note-label" htmlFor="manual-resize-target">Target size</label>
          <select
            id="manual-resize-target"
            className="manual-resize-select"
            value={selectedType}
            onChange={(event) => { setSelectedType(event.target.value); setConfirmed(false); }}
            disabled={inProgress || saving}
          >
            <option value="">Choose a compatible size</option>
            {options.options.map((option) => (
              <option key={option.instanceType} value={option.instanceType}>
                  {sizeDirection(option)} · {option.instanceType} · {option.vcpus} vCPU · {Number(option.memoryGiB).toFixed(1)} GiB RAM
              </option>
            ))}
          </select>

          {selectedOption && (
            <div className="manual-resize-preview">
              <b>{options.currentInstanceType} → {selectedOption.instanceType}</b>
              <span>Current: {options.currentVcpus} vCPU · {Number(options.currentMemoryGiB).toFixed(1)} GiB RAM</span>
              <span>Target: {selectedOption.vcpus} vCPU · {Number(selectedOption.memoryGiB).toFixed(1)} GiB RAM</span>
              <small>Manual size changes do not include a live price quote. Your AWS bill may increase or decrease; check regional pricing and any discounts.</small>
            </div>
          )}

          <label className="resize-confirm">
            <input
              type="checkbox"
              checked={confirmed}
              disabled={!selectedType || inProgress || saving}
              onChange={(event) => setConfirmed(event.target.checked)}
            />
            <span>I understand this stops the instance temporarily, may interrupt service or change its public IP, and can change its cost.</span>
          </label>
          <button
            className="primary-btn"
            onClick={queueResize}
            disabled={!selectedType || !confirmed || inProgress || saving}
          >
            {saving ? "Queueing resize…" : selectedType ? `Queue resize to ${selectedType}` : "Choose a target size"}
          </button>
        </div>
      )}
      {error && <p className="resize-error" role="alert">{error}</p>}
      <p className="resize-muted">Manual changes still require the CostPilotResize=true tag and are blocked for production, Spot, Auto Scaling, and Terraform-managed instances.</p>
    </Panel>
  );
}

function ResourceDetail({ resource, metrics, navigate, onGenerate, currency, onResizeCompleted }) {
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
          <span>Resource cost</span>
          <strong>{resource.cost == null ? "Not allocated" : money(resource.cost, currency)}</strong>
          <small>{resource.cost == null
            ? "Cost Explorer data is available at account/service level, not for this instance."
            : "From cost records linked to this resource."}</small>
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
      {resource.type === "EC2" && (
        <div className="manual-resize-section">
          <ManualResizePanel resource={resource} onResizeCompleted={onResizeCompleted} />
        </div>
      )}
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

function Approvals({ recs, openRec }) {
  const pendingRecommendations = recs.filter((recommendation) =>
    recommendation.status === "PENDING"
      && recommendation.recommendationType === "RIGHTSIZE_EC2"
      && recommendation.hasPriceEstimate
  );
  return (
    <>
      <PageHeader
        eyebrow="GOVERNANCE"
        title="Approvals"
        subtitle={`${pendingRecommendations.length} action${pendingRecommendations.length !== 1 ? "s" : ""} awaiting your decision.`}
      />
      <div className="approval-banner">
        <ShieldCheck size={20} />
        <div>
          <b>Guarded development changes require approval</b>
          <span>Review the evidence, downtime, and savings estimate before approving an eligible non-production instance.</span>
        </div>
      </div>
      {pendingRecommendations.length === 0 && (
        <div className="empty-state"><Check size={22} />Nothing waiting on you right now.</div>
      )}
      <div className="approval-grid">
        {pendingRecommendations.map((r) => (
          <div className="approval-card card" key={r.id}>
            <div className="rec-top">
              <Badge risk={r.risk} />
              <strong>{r.hasPriceEstimate ? money(r.savings, r.currency) : "No estimate"}<small>{r.hasPriceEstimate ? "/mo" : ""}</small></strong>
            </div>
            <h3>{r.type} · {r.name}</h3>
            <p>{r.from} → {r.to}</p>
            <div className="approval-meta">
              <span>Requested by <b>{r.generatedBy || "Backend"}</b></span>
              <span>{r.env}</span>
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

function AuditLog({ rows, loading, error, onRefresh }) {
  const [query, setQuery] = useState("");
  const [category, setCategory] = useState("ALL");
  const [resultFilter, setResultFilter] = useState("ALL");
  const isResizeAction = (action) => action.startsWith("EC2_RESIZE_")
    || action.startsWith("EC2_MANUAL_RESIZE_")
    || action === "MANUAL_RESIZE_QUEUED";
  const categoryFor = (action) => isResizeAction(action)
    ? "RESIZE"
    : action.startsWith("RECOMMENDATION_")
      ? "RECOMMENDATIONS"
      : action.startsWith("AWS_")
        ? "AWS_SYNC"
        : "OTHER";
  const labelFor = (action) => {
    if (action.startsWith("EC2_RESIZE_")) {
      return `Resize · ${action.slice("EC2_RESIZE_".length).toLowerCase().replaceAll("_", " ")}`;
    }
    if (action.startsWith("EC2_MANUAL_RESIZE_")) {
      return `Manual resize · ${action.slice("EC2_MANUAL_RESIZE_".length).toLowerCase().replaceAll("_", " ")}`;
    }
    if (action === "MANUAL_RESIZE_QUEUED") return "Manual resize · queued";
    return action.toLowerCase().replaceAll("_", " ").replace(/^./, (letter) => letter.toUpperCase());
  };
  const visibleRows = rows.filter((row) => {
    const matchesCategory = category === "ALL" || categoryFor(row.action) === category;
    const matchesResult = resultFilter === "ALL" || row.result === resultFilter;
    const text = [row.actor, row.action, row.summary, row.resourceId, row.resourceName,
      row.regionCode, row.accountName].filter(Boolean).join(" ").toLowerCase();
    return matchesCategory && matchesResult && text.includes(query.trim().toLowerCase());
  });
  const failedCount = rows.filter((row) => ["FAILURE", "PARTIAL"].includes(row.result)).length;
  const resizeCount = rows.filter((row) => isResizeAction(row.action)).length;
  const resultClass = (result) => String(result || "").toLowerCase().replaceAll("_", "-");

  return (
    <>
      <PageHeader
        eyebrow="GOVERNANCE"
        title="Audit log"
        subtitle="Account-scoped history of AWS syncs, recommendations, decisions, and resize progress."
      />
      <div className="audit-summary">
        <div><span>Events loaded</span><b>{rows.length}</b><small>Most recent account activity</small></div>
        <div><span>Resize steps</span><b>{resizeCount}</b><small>Recommendation and manual resize events</small></div>
        <div><span>Needs attention</span><b>{failedCount}</b><small>Failed or partially completed actions</small></div>
      </div>
      <Panel title={`Recent events · ${visibleRows.length}`}>
        <div className="audit-toolbar">
          <label className="search-box audit-search">
            <Search size={15} />
            <input
              aria-label="Search audit events"
              value={query}
              onChange={(event) => setQuery(event.target.value)}
              placeholder="Search activity…"
            />
          </label>
          <label className="select">
            <select aria-label="Filter audit events by category" value={category} onChange={(event) => setCategory(event.target.value)}>
              <option value="ALL">All activity</option>
              <option value="AWS_SYNC">AWS sync</option>
              <option value="RECOMMENDATIONS">Recommendations</option>
              <option value="RESIZE">Resize jobs</option>
            </select>
            <ChevronDown size={14} />
          </label>
          <label className="select">
            <select aria-label="Filter audit events by result" value={resultFilter} onChange={(event) => setResultFilter(event.target.value)}>
              <option value="ALL">All results</option>
              <option value="SUCCESS">Success</option>
              <option value="PARTIAL">Partial</option>
              <option value="FAILURE">Failed</option>
              <option value="REJECTED">Rejected</option>
              <option value="IN_PROGRESS">In progress</option>
            </select>
            <ChevronDown size={14} />
          </label>
          <button className="secondary-btn" type="button" onClick={onRefresh} disabled={loading}>
            <RefreshCw size={14} /> {loading ? "Refreshing…" : "Refresh"}
          </button>
        </div>
        {error && <div className="audit-error" role="alert">{error}</div>}
        {loading && rows.length === 0 ? (
          <div className="empty-inline">Loading audit history…</div>
        ) : visibleRows.length === 0 ? (
          <div className="audit-empty">
            <ShieldCheck size={22} />
            <b>{rows.length ? "No events match these filters" : "No activity recorded yet"}</b>
            <span>{rows.length
              ? "Try another search or filter."
              : "AWS syncs, generated recommendations, approval decisions, and resize progress will appear here."}</span>
          </div>
        ) : (
        <div className="table-wrap">
          <table>
            <thead><tr><th>Time</th><th>Actor</th><th>Activity</th><th>Resource</th><th>Region</th><th>Result</th></tr></thead>
            <tbody>
              {visibleRows.map((row) => (
                <tr key={row.id}>
                  <td className="mono audit-time">{new Date(row.occurredAt).toLocaleString()}</td>
                  <td><b>{row.actor}</b><small>{row.accountName || "Selected account"}</small></td>
                  <td className="audit-activity">
                    <b>{labelFor(row.action)}</b>
                    <span>{row.summary}</span>
                    {row.recommendationId && <small>Recommendation {row.recommendationId.slice(0, 8)}</small>}
                  </td>
                  <td className="mono">{row.resourceName || row.resourceId || "Account activity"}
                    {row.resourceName && row.resourceId && row.resourceName !== row.resourceId
                      ? <small>{row.resourceId}</small> : null}
                  </td>
                  <td>{row.regionCode || "—"}</td>
                  <td><span className={`status ${resultClass(row.result)}`}>{row.result.replaceAll("_", " ")}</span></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        )}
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
  onAddAccount,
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
      <button
        className="icon-btn account-add-btn"
        type="button"
        onClick={onAddAccount}
        aria-label="Add AWS account"
        title="Add AWS account"
      >
        <Plus size={17} />
      </button>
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

function AccountOnboarding({ onAddAccount }) {
  return (
    <section className="account-onboarding card">
      <div className="auth-brand-mark"><Database size={22} /></div>
      <p className="auth-eyebrow">GETTING STARTED</p>
      <h1>Connect an AWS account</h1>
      <p className="auth-subtitle">
        Add the AWS account ID and the read-only IAM role CostPilot should assume.
        CostPilot does not ask you to enter AWS access keys here.
      </p>
      <ol>
        <li>Create a role in AWS with the CostPilot deployment identity in its trust policy.</li>
        <li>Grant the role the read permissions listed in the deployment guide.</li>
        <li>Add the account, discover regions, enable at least one region, then run Sync AWS. A configured default region is enabled automatically when available.</li>
      </ol>
      <button className="primary-btn" type="button" onClick={onAddAccount}>
        <Plus size={16} /> Add AWS account
      </button>
    </section>
  );
}

function AddAwsAccountDialog({ onClose, onCreate }) {
  const [name, setName] = useState("");
  const [awsAccountId, setAwsAccountId] = useState("");
  const [roleArn, setRoleArn] = useState("");
  const [defaultRegion, setDefaultRegion] = useState("");
  const [error, setError] = useState("");
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    const onKeyDown = (event) => {
      if (event.key === "Escape" && !saving) onClose();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [onClose, saving]);

  const submit = async (event) => {
    event.preventDefault();
    if (saving) return;

    const normalizedId = awsAccountId.trim();
    const normalizedRoleArn = roleArn.trim();
    const normalizedName = name.trim();
    if (!/^\d{12}$/.test(normalizedId)) {
      setError("Enter the 12-digit AWS account ID.");
      return;
    }
    if (!normalizedName) {
      setError("Enter a name for this account.");
      return;
    }
    const roleMatch = normalizedRoleArn.match(/^arn:[a-z0-9-]+:iam::(\d{12}):role\/.+$/);
    if (!roleMatch) {
      setError("Enter a valid IAM role ARN, including its role name.");
      return;
    }
    if (roleMatch[1] !== normalizedId) {
      setError("The AWS account ID in the role ARN must match the account ID above.");
      return;
    }

    setSaving(true);
    setError("");
    try {
      await onCreate({
        accountId: normalizedId,
        name: normalizedName,
        roleArn: normalizedRoleArn,
        defaultRegion: defaultRegion.trim() || null,
      });
    } catch (requestError) {
      setError(requestErrorMessage(requestError, "Could not add this AWS account."));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="account-modal-overlay" onMouseDown={(event) => {
      if (event.target === event.currentTarget && !saving) onClose();
    }}>
      <section className="account-modal auth-card" role="dialog" aria-modal="true" aria-labelledby="account-modal-title">
        <button className="icon-btn account-modal-close" type="button" aria-label="Close" onClick={onClose} disabled={saving}>
          <X size={17} />
        </button>
        <div className="auth-brand-mark"><Database size={22} /></div>
        <p className="auth-eyebrow">AWS CONNECTION</p>
        <h1 id="account-modal-title">Add AWS account</h1>
        <p className="auth-subtitle">CostPilot stores the role ARN and assumes it when syncing. AWS access keys are not collected by this form.</p>

        <form className="login-form" onSubmit={submit} noValidate>
          <label htmlFor="aws-account-name">Account name</label>
          <input id="aws-account-name" autoFocus value={name} onChange={(event) => setName(event.target.value)} placeholder="Production" disabled={saving} />

          <label htmlFor="aws-account-id">AWS account ID</label>
          <input id="aws-account-id" inputMode="numeric" maxLength={12} value={awsAccountId} onChange={(event) => setAwsAccountId(event.target.value.replace(/\D/g, ""))} placeholder="123456789012" disabled={saving} />

          <label htmlFor="aws-role-arn">IAM role ARN</label>
          <input id="aws-role-arn" value={roleArn} onChange={(event) => setRoleArn(event.target.value)} placeholder="arn:aws:iam::123456789012:role/CostPilotReadOnlyRole" disabled={saving} />
          <small className="account-form-hint">The role must trust the AWS identity used by this CostPilot deployment.</small>

          <label htmlFor="aws-default-region">Default region <span>(optional)</span></label>
          <input id="aws-default-region" value={defaultRegion} onChange={(event) => setDefaultRegion(event.target.value)} placeholder="us-east-1" disabled={saving} />
          <small className="account-form-hint">First discovery enables only this region if available. If left blank or unavailable, enable a region in Region settings before syncing resources.</small>

          {error && <p className="account-form-error" role="alert">{error}</p>}
          <div className="account-form-actions">
            <button className="secondary-btn" type="button" onClick={onClose} disabled={saving}>Cancel</button>
            <button className="primary-btn" type="submit" disabled={saving}>
              {saving ? "Adding…" : "Add account"}
            </button>
          </div>
        </form>
      </section>
    </div>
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
  const [accountDialogOpen, setAccountDialogOpen] = useState(false);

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
  const [costForecast, setCostForecast] = useState(emptyCostForecast);

const [forecastLoading, setForecastLoading] = useState(false);
  const [resources, setResources] = useState([]);
  const [recs, setRecs] = useState([]);
  const [audit, setAudit] = useState([]);
  const [auditLoading, setAuditLoading] = useState(false);
  const [auditError, setAuditError] = useState("");
  const [tfItems, setTfItems] = useState([]);

  const [loading, setLoading] = useState(true);
  const [syncing, setSyncing] = useState(false);
  const [error, setError] = useState("");
  const [errorStatus, setErrorStatus] = useState(null);

  const dashboardRequestSequence = useRef(0);
  const auditRequestSequence = useRef(0);
  const costTrendRequestSequence = useRef(0);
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

  const loadAuditData = async (selectedAccountId = accountId) => {
    const requestId = ++auditRequestSequence.current;
    if (!selectedAccountId) {
      setAudit([]);
      setAuditError("");
      setAuditLoading(false);
      return;
    }
    setAuditLoading(true);
    setAuditError("");
    try {
      const result = await api.getAuditEvents(selectedAccountId, 200);
      if (requestId === auditRequestSequence.current
          && activeAccountId.current === selectedAccountId) {
        setAudit(Array.isArray(result) ? result : []);
      }
    } catch (loadError) {
      if (requestId === auditRequestSequence.current
          && activeAccountId.current === selectedAccountId) {
        setAuditError(requestErrorMessage(loadError, "Could not load audit history."));
      }
    } finally {
      if (requestId === auditRequestSequence.current) setAuditLoading(false);
    }
  };

  const navigate = (name) => {
    setPage(name);
    setMobileOpen(false);
    if (name === "Audit Log") void loadAuditData(accountId);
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
        setAudit([]);
        setAuditError("");
        setSelectedResource(null);
        setSelectedResourceMetrics([]);
        return;
      }

      if (activeAccountId.current !== resolvedAccountId) {
        activeAccountId.current = resolvedAccountId;
        setAccountId(resolvedAccountId);
      }
      void loadAuditData(resolvedAccountId);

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
            resourceCosts.has(resource.id) ? resourceCosts.get(resource.id) : null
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
          let executionAction = null;
          try {
            evidence = await api.getRecommendationEvidence(recommendation.id);
          } catch {
            evidence = [];
          }
          if (!String(recommendation.status || "").toUpperCase().includes("PENDING")) {
            try {
              executionAction = await api.getRecommendationAction(recommendation.id);
            } catch {
              executionAction = null;
            }
          }

          return mapRecommendation(
            recommendation,
            resourceById,
            Array.isArray(evidence) ? evidence : [],
            dashboardData?.currency || costSummaryData?.currency || "USD",
            executionAction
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
  }, [period, accountId]);

  const handleAccountChange = async (nextAccountId) => {
    if (!nextAccountId || nextAccountId === activeAccountId.current) return;
    activeAccountId.current = nextAccountId;
    costTrendRequestSequence.current++;
    forecastRequestSequence.current++;
    dashboardRequestSequence.current++;
    setAccountId(nextAccountId);
    setPage("Dashboard");
    setLoading(true);
    setError("");
    setErrorStatus(null);
    setDashboard(emptyDashboard);
    setCostTrend([]);
    setCostForecast(emptyCostForecast);
    setResources([]);
    setRecs([]);
    setAudit([]);
    setAuditError("");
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

  const handleCreateAccount = async (accountRequest) => {
    const createdAccount = await api.createAccount(accountRequest);
    setAccountDialogOpen(false);
    showToast("AWS account added. Discover regions and enable at least one before syncing resources.");
    await handleAccountChange(createdAccount.id);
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
      const result = await api.syncAccountData(syncingAccountId);
      if (activeAccountId.current !== syncingAccountId) return;
      await loadRegionConfigurations(syncingAccountId);
      if (activeAccountId.current !== syncingAccountId) return;
      if (regionSyncRequestId === regionDiscoverySequence.current) {
        setRegionDiscoveryLoading(false);
      }
      const summary = `${result.regionsDiscovered} regions, ${result.resourcesDiscovered} resources, ${result.costRecordsSaved} cost rows, `
        + `${result.metricSamplesSaved} metric samples; ${result.recommendationsGenerated} recommendations.`;
      const warnings = [
        !result.regionSyncSucceeded ? "Region discovery failed." : "",
        !result.resourceSyncSucceeded ? "EC2 inventory sync failed; check Region settings and role permissions." : "",
        !result.costSyncSucceeded ? "Cost Explorer sync failed." : "",
        result.metricSyncSucceeded === false || result.metricSyncFailures > 0
          ? `${result.metricSyncFailures || 0} metric syncs failed.` : "",
        !result.recommendationGenerationSucceeded ? "Recommendation generation failed." : "",
      ].filter(Boolean);
      showToast([summary, ...warnings].join(" "));
      await Promise.all([
        loadData(syncingAccountId),
        loadCostTrend(costTrendDays, syncingAccountId),
        loadCostForecast(syncingAccountId),
      ]);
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

  const handleResizeActionChanged = (recommendationId, action) => {
    const status = String(action?.status || "").toUpperCase();
    const previousStatus = String(recs.find((item) => item.backendId === recommendationId)
      ?.executionAction?.status || "").toUpperCase();
    const recommendationStatus = status === "REJECTED"
      ? "REJECTED"
      : status === "SUCCEEDED"
        ? "APPLIED"
        : status === "FAILED"
          ? "FAILED"
          : "APPROVED";
    const update = (recommendation) => recommendation.backendId === recommendationId
      ? { ...recommendation, status: recommendationStatus, executionAction: action }
      : recommendation;
    setRecs((current) => current.map(update));
    setDrawerRec((current) => current?.backendId === recommendationId
      ? update(current)
      : current);
    if (previousStatus !== status) void loadAuditData(accountId);
    if (["REJECTED", "SUCCEEDED", "FAILED"].includes(status)) {
      void loadData(accountId);
    }
  };

  const handleManualResizeCompleted = (targetInstanceType) => {
    const selectedId = selectedResource?.id;
    if (selectedId) {
      setSelectedResource((current) => current?.id === selectedId
        ? {
            ...current,
            instance: targetInstanceType,
            raw: { ...current.raw, instanceType: targetInstanceType, status: "running" },
            status: "running",
          }
        : current);
    }
    void loadData(accountId);
    void loadAuditData(accountId);
    showToast(`Instance resize completed: ${targetInstanceType}.`);
  };

  const handleUnsupportedAction = (message) => {
    showToast(message);
    setDrawerRec(null);
  };

  const badges = {
    Recommendations: recs.length,
    Approvals: recs.filter((recommendation) => recommendation.status === "PENDING"
      && recommendation.recommendationType === "RIGHTSIZE_EC2"
      && recommendation.hasPriceEstimate).length,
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
          onAddAccount={() => setAccountDialogOpen(true)}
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

          {!loading && !error && accounts.length === 0 && (
            <AccountOnboarding onAddAccount={() => setAccountDialogOpen(true)} />
          )}

          {!loading && accounts.length > 0 && page === "Dashboard" && (
            <Dashboard
              accountId={accountId}
              recs={recs}
              tfItems={tfItems}
              audit={audit}
              dashboard={dashboard}
              costForecast={costForecast}
              forecastLoading={forecastLoading}
              currency={currency}
              period={period}
              navigate={navigate}
              openRec={handleReviewRecommendation}
              costTrend={costTrend}
              costTrendLoading={costTrendLoading}
            />
          )}

          {!loading && accounts.length > 0 && page === "Recommendations" && (
            <Recommendations
              recs={recs}
              currency={currency}
              openRec={handleReviewRecommendation}
            />
          )}

          {!loading && accounts.length > 0 && page === "Resources" && (
            <Resources
              resources={resources}
              navigate={navigate}
              openResource={openResource}
              onSync={handleSync}
              syncing={syncing}
              currency={currency}
            />
          )}

          {!loading && accounts.length > 0 && page === "Resource Detail" && (
            <ResourceDetail
              resource={selectedResource}
              metrics={selectedResourceMetrics}
              navigate={navigate}
              currency={currency}
              onResizeCompleted={handleManualResizeCompleted}
              onGenerate={() =>
                handleUnsupportedAction(
                  "Terraform generation is not connected yet. The backend Terraform job API is the next execution layer."
                )
              }
            />
          )}

          {!loading && accounts.length > 0 && page === "Terraform Center" && (
            <TerraformCenter
              items={tfItems}
              onApply={() =>
                handleUnsupportedAction(
                  "Terraform apply is not connected yet. No frontend action is pretending to modify AWS."
                )
              }
            />
          )}

          {!loading && accounts.length > 0 && page === "Agent Activity" && (
            <AgentActivity accountId={accountId} />
          )}

          {!loading && accounts.length > 0 && page === "Approvals" && (
            <Approvals
              recs={recs}
              openRec={handleReviewRecommendation}
            />
          )}

          {!loading && accounts.length > 0 && page === "Forecast" && (
            <Forecast
              dashboard={dashboard}
              currency={currency}
              costForecast={costForecast}
              forecastLoading={forecastLoading}
            />
          )}

          {!loading && accounts.length > 0 && page === "Audit Log" && (
            <AuditLog
              rows={audit}
              loading={auditLoading}
              error={auditError}
              onRefresh={() => loadAuditData(accountId)}
            />
          )}

          {!loading && accounts.length > 0 && page === "Dashboard" && !error && (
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

      {accountDialogOpen && (
        <AddAwsAccountDialog
          onClose={() => setAccountDialogOpen(false)}
          onCreate={handleCreateAccount}
        />
      )}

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
          onActionChanged={handleResizeActionChanged}
        />
      )}

      <Toast message={toast} />
    </div>
  );
}

createRoot(document.getElementById("root")).render(<AuthenticatedRoot />);
