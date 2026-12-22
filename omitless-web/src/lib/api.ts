import type { AddPackingItemDTO, ApplyChangesDTO, AssistantMessageDTO, AssistantReplyVO, GeoCityVO, PageResult, PackingItemVO, PackingPlanSummaryVO, PackingPlanVO, PatchPackingItemDTO, Result, UserVO } from "./types"

// 响应码与后端 ErrorCodeEnum 保持一致
const CODE_OK = "200"
const CODE_SYSTEM_ERROR = "500"
const CODE_UNAUTHORIZED = "10003"
// 全站生成并发已满，稍后重试即可
export const CODE_SERVICE_BUSY = "10006"
// 业务校验不通过；注册接口只在用户名已被注册时返回
export const CODE_BUSINESS_INVALID = "40001"
// 资源不存在；登录接口在用户名未注册时返回
export const CODE_NOT_FOUND = "10005"

export class ApiError extends Error {
  constructor(public code: string, message: string, public httpStatus: number) {
    super(message)
    this.name = "ApiError"
  }
}

// 只有服务端明确答复未登录才算登录失效；断网、网关超时或服务重启都不算
export function isUnauthorized(error: unknown): boolean {
  return error instanceof ApiError && (error.httpStatus === 401 || error.code === CODE_UNAUTHORIZED)
}

// 本地只存不含身份信息的布尔会话提示位，让未登录访客首屏跳过必返 401 的 /api/auth/me 请求
const SESSION_HINT_KEY = "omitless_has_session"

export function hasSessionHint(): boolean {
  try {
    return window.localStorage.getItem(SESSION_HINT_KEY) === "1"
  } catch {
    // 存储不可用时无法读取本地提示位，回退为向服务端核验 Cookie
    return true
  }
}

export function markSessionHint(): void {
  try {
    window.localStorage.setItem(SESSION_HINT_KEY, "1")
  } catch {
    // 存储受限时忽略，真实会话仍由 HttpOnly Cookie 维持
  }
}

export function clearSessionHint(): void {
  try {
    window.localStorage.removeItem(SESSION_HINT_KEY)
  } catch {
    // 存储受限时忽略
  }
}

export function redirectToLogin(message = "请先登录"): void {
  window.location.assign(`/login?reason=${encodeURIComponent(message)}&from=${encodeURIComponent(window.location.pathname)}`)
}

// 每个请求带上 X-Request-Id，后端日志按它关联
async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const response = await fetch(path, { ...init, credentials: "include", headers: { "Content-Type": "application/json", "X-Request-Id": crypto.randomUUID(), ...init.headers } })
  let body: Result<T>
  try {
    body = await response.json() as Result<T>
  } catch {
    throw new ApiError(CODE_SYSTEM_ERROR, "请求失败，请稍后重试", response.status)
  }
  if (response.ok && body.errorCode === CODE_OK) return body.data as T
  const error = new ApiError(body.errorCode || CODE_SYSTEM_ERROR, body.userTip || "请求失败，请稍后重试", response.status)
  if (isUnauthorized(error)) {
    if (path === "/api/auth/me" || !path.startsWith("/api/auth/")) clearSessionHint()
    if (!path.startsWith("/api/auth/")) redirectToLogin(error.message)
  }
  throw error
}

export const api = {
  listCities: () => request<GeoCityVO[]>("/api/cities"),
  me: async () => {
    const user = await request<UserVO>("/api/auth/me")
    markSessionHint()
    return user
  },
  login: async (username: string, password: string) => {
    const user = await request<UserVO>("/api/auth/login", { method: "POST", body: JSON.stringify({ username, password }) })
    markSessionHint()
    return user
  },
  register: async (username: string, password: string) => {
    const user = await request<UserVO>("/api/auth/register", { method: "POST", body: JSON.stringify({ username, password }) })
    markSessionHint()
    return user
  },
  logout: async () => {
    await request<void>("/api/auth/logout", { method: "POST" })
    clearSessionHint()
  },
  listPlans: (pageNo: number, pageSize: number) => request<PageResult<PackingPlanSummaryVO>>(`/api/plans?pageNo=${pageNo}&pageSize=${pageSize}`),
  getPlan: (id: string) => request<PackingPlanVO>(`/api/plans/${id}`),
  addItem: (planId: string, body: AddPackingItemDTO) =>
    request<PackingItemVO>(`/api/plans/${planId}/items`, { method: "POST", body: JSON.stringify(body) }),
  editItem: (planId: string, itemId: string, body: PatchPackingItemDTO) =>
    request<PackingItemVO>(`/api/plans/${planId}/items/${itemId}`, { method: "POST", body: JSON.stringify(body) }),
  applyChanges: (planId: string, body: ApplyChangesDTO) =>
    request<PackingPlanVO>(`/api/plans/${planId}/items/batch`, { method: "POST", body: JSON.stringify(body) }),
  assistantMessage: (planId: string, body: AssistantMessageDTO) =>
    request<AssistantReplyVO>(`/api/plans/${planId}/assistant/messages`, { method: "POST", headers: { "X-Request-Id": body.requestId }, body: JSON.stringify(body) }),
}
