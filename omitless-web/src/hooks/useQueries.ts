import { type QueryClient, useMutation, useQuery, useQueryClient } from "@tanstack/react-query"
import { api, clearSessionHint, markSessionHint } from "@/lib/api"
import type { AddPackingItemDTO, ApplyChangesDTO, AssistantMessageDTO, PackingItemVO, PackingPlanVO, PatchPackingItemDTO, UserVO } from "@/lib/types"
import { PAGE_SIZE } from "@/lib/constants"
import { qk } from "@/lib/query"

export function useMe(enabled = true) {
  return useQuery({ queryKey: qk.me, queryFn: api.me, enabled })
}

export function usePlans(pageNo: number) {
  return useQuery({
    queryKey: [...qk.plans, pageNo],
    queryFn: () => api.listPlans(pageNo, PAGE_SIZE),
  })
}

export function usePlan(id: string | undefined) {
  return useQuery({ queryKey: qk.plan(id ?? ""), queryFn: () => api.getPlan(id!), enabled: !!id })
}

// 登录与注册接口直接返回当前用户，写入缓存即可进入受保护路由，不再二次请求 /api/auth/me
function applyAuthenticatedUser(client: QueryClient, user: UserVO) {
  markSessionHint()
  client.removeQueries({ queryKey: qk.plans })
  client.removeQueries({ queryKey: ["plan"] })
  client.setQueryData(qk.me, user)
}

export function useLogin() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: ({ username, password }: { username: string; password: string }) => api.login(username, password),
    onSuccess: user => applyAuthenticatedUser(client, user),
  })
}

// 注册成功后服务端已写入登录 Cookie，与登录一样直接写入当前用户缓存
export function useRegister() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: ({ username, password }: { username: string; password: string }) => api.register(username, password),
    onSuccess: user => applyAuthenticatedUser(client, user),
  })
}

export function useLogout() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: api.logout,
    onSuccess: () => {
      clearSessionHint()
      // 保留公开的城市列表缓存，退出后再次登录不必重新拉取
      client.removeQueries({ predicate: query => query.queryKey[0] !== qk.cities[0] })
    },
  })
}

export type EditItemVariables = { itemId: string; body: PatchPackingItemDTO }

// 计划页按这个 key 找出正在保存的物品，只锁对应那一项
export const editItemKey = (planId: string) => ["editItem", planId] as const

// 只替换计划里的这一项，其余物品保持原引用
function patchItem(plan: PackingPlanVO, itemId: string, patch: Partial<PackingItemVO>): PackingPlanVO {
  return { ...plan, items: plan.items.map(item => item.id === itemId ? { ...item, ...patch } : item) }
}

export function useEditItem(planId: string) {
  const client = useQueryClient()
  const key = qk.plan(planId)
  return useMutation({
    mutationKey: editItemKey(planId),
    mutationFn: ({ itemId, body }: EditItemVariables) => api.editItem(planId, itemId, body),
    // 勾选和跳过先改缓存，界面立即响应；改名、改分区等会清空引用，仍以服务端返回为准
    onMutate: async ({ itemId, body: { state } }) => {
      if (!state) return
      // 先取消进行中的详情请求，免得旧数据回来覆盖乐观状态
      await client.cancelQueries({ queryKey: key })
      const previous = client.getQueryData<PackingPlanVO>(key)?.items.find(item => item.id === itemId)?.state
      client.setQueryData<PackingPlanVO>(key, plan => plan && patchItem(plan, itemId, { state }))
      return { previous }
    },
    // 只回滚出错的这一项，不用整份快照，免得撤掉同时在保存的其他物品
    onError: (_error, { itemId }, context) => {
      const previous = context?.previous
      if (previous) client.setQueryData<PackingPlanVO>(key, plan => plan && patchItem(plan, itemId, { state: previous }))
    },
    // 接口返回修改后的物品，直接写回缓存，不再整份重拉计划详情
    onSuccess: item => {
      client.setQueryData<PackingPlanVO>(key, plan => plan && patchItem(plan, item.id, item))
    },
    // 历史列表里的进度统计随之变化
    onSettled: () => client.invalidateQueries({ queryKey: qk.plans }),
  })
}

export function useApplyChanges(planId: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (body: ApplyChangesDTO) => api.applyChanges(planId, body),
    // 接口返回应用后的完整计划，直接写入缓存，列表里的统计另行刷新
    onSuccess: plan => {
      client.setQueryData(qk.plan(planId), plan)
      return client.invalidateQueries({ queryKey: qk.plans })
    },
  })
}

export function useAssistantMessage(planId: string) {
  return useMutation({ mutationFn: (body: AssistantMessageDTO) => api.assistantMessage(planId, body) })
}

export function useAddItem(planId: string) {
  const client = useQueryClient()
  return useMutation({ mutationFn: (body: AddPackingItemDTO) => api.addItem(planId, body), onSuccess: () => Promise.all([client.invalidateQueries({ queryKey: qk.plan(planId) }), client.invalidateQueries({ queryKey: qk.plans })]) })
}
