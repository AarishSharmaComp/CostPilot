const API_BASE = (import.meta.env.VITE_API_BASE_URL || "/api").replace(/\/$/, "");

export class ApiError extends Error {
  constructor(message, status, code = null) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.code = code;
  }
}

let unauthorizedHandler = null;

export function setUnauthorizedHandler(handler) {
  unauthorizedHandler = handler;
}

async function readResponse(response) {
  const text = await response.text();
  if (!response.ok) {
    let message = response.statusText || "Request failed";
    let code = null;
    try {
      const body = JSON.parse(text);
      message = body.message || body.error || message;
      code = body.code || null;
    } catch {
      if (text) message = text;
    }
    throw new ApiError(message, response.status, code);
  }

  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return text;
  }
}

async function getCsrfToken() {
  let response;
  try {
    response = await fetch(`${API_BASE}/auth/csrf`, {
      method: "GET",
      credentials: "include",
      headers: { Accept: "application/json" },
    });
  } catch {
    throw new ApiError("Could not connect to the CostPilot backend.", 0);
  }

  const csrf = await readResponse(response);
  if (!csrf?.headerName || !csrf?.token) {
    throw new ApiError("The server did not provide a CSRF token.", response.status || 500);
  }
  return csrf;
}

async function request(path, options = {}) {
  const method = (options.method || "GET").toUpperCase();
  const headers = new Headers({
    Accept: "application/json",
    "Content-Type": "application/json",
  });
  new Headers(options.headers || {}).forEach((value, key) => headers.set(key, value));

  if (!["GET", "HEAD", "OPTIONS"].includes(method)) {
    const csrf = await getCsrfToken();
    headers.set(csrf.headerName, csrf.token);
  }

  let response;
  try {
    response = await fetch(`${API_BASE}${path}`, {
      ...options,
      method,
      headers,
      credentials: "include",
    });
  } catch {
    throw new ApiError("Could not connect to the CostPilot backend.", 0);
  }

  try {
    return await readResponse(response);
  } catch (error) {
    // Login and /me own their unauthenticated states. Protected API 401s
    // invalidate the frontend session; 403 and 503 leave it intact.
    if (
      error.status === 401 &&
      path !== "/auth/login" &&
      path !== "/auth/me" &&
      unauthorizedHandler
    ) {
      unauthorizedHandler();
    }
    throw error;
  }
}

export const api = {
  health: () => request("/health"),

  getCurrentUser: () => request("/auth/me"),
  login: (email, password) =>
    request("/auth/login", {
      method: "POST",
      body: JSON.stringify({ email: email.trim().toLowerCase(), password }),
    }),
  logout: () => request("/auth/logout", { method: "POST" }),

  getAccounts: () => request("/aws/accounts"),
  getDashboard: () => request("/dashboard"),

  getResources: (accountId) =>
    request(accountId ? `/aws/resources/account/${accountId}` : "/aws/resources"),

  getResourceMetrics: (resourceId, metricName = "CPUUtilization") =>
    request(`/aws/resources/${resourceId}/metrics/${encodeURIComponent(metricName)}`),

  getCosts: () => request("/aws/costs"),
  getCostSummary: () => request("/aws/costs/summary"),
  getCostForecast: (accountId) =>
    request(`/aws/costs/forecast?accountId=${encodeURIComponent(accountId)}`),
  getGrossUsage: (days = 30) =>
    request(`/aws/costs/gross-usage?days=${days}`),
  getCostTrend: (days = 30, currentMonth = false) =>
    request(
      currentMonth
        ? "/aws/costs/trend?currentMonth=true"
        : `/aws/costs/trend?days=${days}`
    ),
  getMonthlyUsage: () => request("/aws/costs/monthly-usage"),
  getServiceBreakdown: () => request("/aws/costs/service-breakdown"),

  getRecommendations: (accountId) =>
    request(accountId ? `/recommendations/account/${accountId}` : "/recommendations"),

  getRecommendationEvidence: (recommendationId) =>
    request(`/recommendations/${recommendationId}/evidence`),

  chatWithAgent: (message, accountId) =>
    request("/agent/chat", {
      method: "POST",
      body: JSON.stringify({ message, accountId }),
    }),

  syncRegions: (accountId) =>
    request(`/aws/regions/sync?accountId=${encodeURIComponent(accountId)}`, {
      method: "POST",
    }),

  syncAccount: (accountId) =>
    request(`/aws/accounts/${accountId}/sync`, { method: "POST" }),

  generateRecommendations: (accountId) =>
    request(`/recommendations/generate/${accountId}`, { method: "POST" }),
};
