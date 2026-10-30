const API_BASE = import.meta.env.VITE_API_BASE_URL || "/api";

async function request(path, options = {}) {
  const response = await fetch(`${API_BASE}${path}`, {
    headers: {
      "Content-Type": "application/json",
      ...(options.headers || {}),
    },
    ...options,
  });

  const text = await response.text();

  if (!response.ok) {
    let message = text;
    try {
      const body = JSON.parse(text);
      message = body.message || body.error || text;
    } catch {
      // Keep the raw response when it is not JSON.
    }
    throw new Error(`${response.status} ${message || response.statusText}`);
  }

  if (!text) return null;

  try {
    return JSON.parse(text);
  } catch {
    return text;
  }
}

export const api = {
  health: () => request("/health"),

  getAccounts: () => request("/aws/accounts"),
  getDashboard: () => request("/dashboard"),

  getResources: (accountId) =>
    request(accountId ? `/aws/resources/account/${accountId}` : "/aws/resources"),

  getResourceMetrics: (resourceId, metricName = "CPUUtilization") =>
    request(`/aws/resources/${resourceId}/metrics/${encodeURIComponent(metricName)}`),

  getCosts: () => request("/aws/costs"),
  getCostSummary: () => request("/aws/costs/summary"),
  getCostForecast: () => request("/aws/costs/forecast"),
  getGrossUsage: (days = 30) =>
  request(`/aws/costs/gross-usage?days=${days}`),
  getCostTrend: (days = 30, currentMonth = false) =>
  request(
    currentMonth
      ? "/aws/costs/trend?currentMonth=true"
      : `/aws/costs/trend?days=${days}`
  ),
  getMonthlyUsage: () =>
  request("/aws/costs/monthly-usage"),
  getServiceBreakdown: () => request("/aws/costs/service-breakdown"),

  getRecommendations: (accountId) =>
    request(accountId ? `/recommendations/account/${accountId}` : "/recommendations"),

  getRecommendationEvidence: (recommendationId) =>
    request(`/recommendations/${recommendationId}/evidence`),

  syncRegions: () => request("/aws/regions/sync", { method: "POST" }),

  syncAccount: (accountId) =>
    request(`/aws/accounts/${accountId}/sync`, { method: "POST" }),

  generateRecommendations: (accountId) =>
    request(`/recommendations/generate/${accountId}`, { method: "POST" }),
};
