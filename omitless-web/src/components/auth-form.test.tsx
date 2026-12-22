import { renderToStaticMarkup } from "react-dom/server"
import { StaticRouter } from "react-router-dom/server"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { expect, it } from "vitest"
import { ApiError } from "@/lib/api"
import { ThemeProvider } from "@/components/theme-provider"
import { AuthForm, authFailure, validateLogin } from "./auth-form"

const wrongPassword = new ApiError("10003", "密码错误，请重新输入", 401)
const unregistered = new ApiError("10005", "该用户名还没有注册", 404)
const taken = new ApiError("40001", "该用户名已被注册，换一个试试", 200)

it("登录本地校验严格按先用户名后密码顺序，且不套用 8 位密码门槛", () => {
  expect(validateLogin("", "")).toEqual({ field: "username", message: "请输入用户名" })
  expect(validateLogin("   ", "123")).toEqual({ field: "username", message: "请输入用户名" })
  // 不符合注册规则的用户名在库里必然不存在，直接报未注册且不校验密码
  expect(validateLogin("abc", "")).toEqual({ field: "username", message: "该用户名还没有注册", action: "去注册" })
  expect(validateLogin("123456", "123")).toEqual({ field: "username", message: "该用户名还没有注册", action: "去注册" })
  // 用户名格式通过后才查密码不是空白（与后端 @NotBlank 一致）；任意非空短密码放行到服务端先查用户是否存在
  expect(validateLogin("nobody", "")).toEqual({ field: "password", message: "请输入密码" })
  expect(validateLogin("nobody", "   ")).toEqual({ field: "password", message: "请输入密码" })
  expect(validateLogin("  nobody  ", "123")).toBeNull()
})

it("登录时密码错误，归到密码并沿用服务端文案", () => {
  expect(authFailure(wrongPassword, false)).toEqual({ message: "密码错误，请重新输入", field: "password" })
})

it("登录时用户名未注册，归到用户名并给出注册入口", () => {
  expect(authFailure(unregistered, false)).toEqual({ message: "该用户名还没有注册", field: "username", action: "用这个用户名注册" })
})

it("注册时用户名已被注册，归到用户名并给出登录入口", () => {
  expect(authFailure(taken, true)).toEqual({ message: "该用户名已被注册，换一个试试", field: "username", action: "直接登录" })
})

it.each([
  ["断网", new TypeError("Failed to fetch"), false, "连接失败，请稍后重试"],
  ["网关返回 502", new ApiError("500", "请求失败，请稍后重试", 502), false, "请求失败，请稍后重试"],
  ["注册过于频繁", new ApiError("10002", "注册过于频繁，请稍后再试", 429), true, "注册过于频繁，请稍后再试"],
  ["账号已停用", new ApiError("10004", "该账号已停用", 403), false, "该账号已停用"],
])("%s：与输入无关，不标记输入框", (_, error, register, message) => {
  expect(authFailure(error, register)).toEqual({ message, field: null })
})

function renderAuth(register: boolean, state?: { username: string }) {
  return renderToStaticMarkup(
    <ThemeProvider><QueryClientProvider client={new QueryClient()}>
      <StaticRouter location={{ pathname: register ? "/register" : "/login", state }}><AuthForm register={register} /></StaticRouter>
    </QueryClientProvider></ThemeProvider>,
  )
}

it.each([["注册页", true], ["登录页", false]])("从另一页切换到%s时预填去空白后的用户名，且 label 不嵌套交互控件", (_, register) => {
  const html = renderAuth(register, { username: "  tester  " })
  expect(html).toMatch(/id="username"[^>]*value="tester"/)
  expect(html).toContain('<label for="username">用户名</label>')
  expect(html).toContain('<label for="password">密码</label>')
  expect(renderAuth(register)).toMatch(/id="username"[^>]*value=""/)
})
