import { QueryClient } from "@tanstack/react-query"
import { ApiError } from "./api"

export const queryClient = new QueryClient({
  defaultOptions: {
    queries: { staleTime: 30_000, retry: (count, error) => !(error instanceof ApiError) && count < 2, refetchOnWindowFocus: false },
    mutations: { retry: false },
  },
})

export const CITIES_STALE_TIME = 30 * 60_000

export const qk = {
  me: ["me"] as const,
  cities: ["cities"] as const,
  plans: ["plans"] as const,
  plan: (id: string) => ["plan", id] as const,
}
