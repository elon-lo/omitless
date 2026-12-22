import { AlertCircle, Check, Eye, EyeOff, LockKeyhole, ShieldCheck, UserRound } from "lucide-react"
import { useEffect, useRef, useState } from "react"
import { Link, useLocation, useNavigate } from "react-router-dom"
import { useQueryClient } from "@tanstack/react-query"
import { Brand, ThemeToggle } from "@/components/brand"
import { TripTicket } from "@/components/trip-ticket"
import { useLogin, useRegister } from "@/hooks/useQueries"
import { api, ApiError, CODE_BUSINESS_INVALID, CODE_NOT_FOUND, isUnauthorized } from "@/lib/api"
import { CITIES_STALE_TIME, qk } from "@/lib/query"
import { type PasswordFeedback, passwordFeedback, usernameProblem } from "@/lib/credentials"

// 示意清单的物品与适用人群；没有人群的一项显示“官方依据”标记
const SHOWCASE_ITEMS = [["身份证", "全员"], ["充电宝", ""], ["儿童防晒霜", "儿童"]] as const

// 登录页产品示意：票根叠一张清单，进入后逐项勾选，表达“逐项核对、不漏带”。
// 内容是固定示例，提醒只写定性要求、不写数字，与“提醒数字须出自官方原文”的约束一致
function PackingShowcase() {
  const [done, setDone] = useState(0)
  useEffect(() => {
    if (window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
      setDone(SHOWCASE_ITEMS.length)
      return
    }
    const timers = SHOWCASE_ITEMS.map((_, index) => window.setTimeout(() => setDone(index + 1), 700 + index * 550))
    return () => timers.forEach(window.clearTimeout)
  }, [])
  return (
    <div className="showcase" aria-hidden="true">
      <TripTicket departure="北京" destination="三亚" transportation="AIR" meta={["2 成人 · 1 儿童", "6 天", "旅游度假"]} />
      <div className="showcase-list">
        <div className="showcase-head"><span>随身必备 <small>{done}/{SHOWCASE_ITEMS.length}</small></span><span className="sample-tag">示例</span></div>
        <ul>
          {SHOWCASE_ITEMS.map(([name, audience], index) => (
            <li className={`showcase-item${index < done ? " done" : ""}`} key={name}>
              <span className="tick"><Check className="icon" /></span>
              <span className="showcase-name">{name}</span>
              {audience ? <small>{audience}</small> : <span className="notice-source-badge">官方依据</span>}
            </li>
          ))}
        </ul>
        <div className="showcase-notice">
          <div className="showcase-notice-head"><ShieldCheck className="icon" />充电宝请随身携带<span className="notice-source-badge">官方依据</span></div>
          <p>充电宝不能放进托运行李，登机时请带在身边。</p>
        </div>
      </div>
    </div>
  )
}

// 注册密码提示：4 段强度条加一句反馈，两行始终占位，内容变化时不推动下面的按钮
function PasswordHint({ feedback }: { feedback: PasswordFeedback }) {
  const ok = feedback.tone === "fair" || feedback.tone === "strong"
  const bad = feedback.tone === "warn" || feedback.tone === "error"
  return (
    <span className={`password-meter ${feedback.tone}`} id="password-hint">
      <span className="password-meter-bar" aria-hidden="true">{[0, 1, 2, 3].map(index => <span className={index < feedback.level ? "on" : undefined} key={index} />)}</span>
      <span className="password-meter-text" role="status" aria-atomic="true">
        {ok && <Check aria-hidden="true" className="icon" />}
        {bad && <AlertCircle aria-hidden="true" className="icon" />}
        <span className="password-meter-message">{feedback.text}</span>
        {feedback.strength && <span className="password-meter-strength">强度：{feedback.strength}</span>}
      </span>
    </span>
  )
}

export const LOGIN_PASSWORD_MAX_LENGTH = 256

// 表单错误：field 是要标红的输入框，null 是与输入无关的错误（断网、限流、账号停用等）；action 是用户名出错时切到另一页的链接文字
type FormError = { message: string; field: "password" | "username" | null; action?: string }

// 登录本地按序校验：先查用户名（不符合注册格式的账号库里必然不存在），通过后再查密码不是空白（与后端 @NotBlank 一致），不套用注册的 8 位门槛
export function validateLogin(username: string, password: string): FormError | null {
  const trimmed = username.trim()
  if (!trimmed) return { field: "username", message: "请输入用户名" }
  if (usernameProblem(trimmed) !== null) return { field: "username", message: "该用户名还没有注册", action: "去注册" }
  if (!password.trim()) return { field: "password", message: "请输入密码" }
  if (password.length > LOGIN_PASSWORD_MAX_LENGTH) return { field: "password", message: "密码太长了，请缩短一些" }
  return null
}

// 提交失败的归类：登录时 password 是密码错误、username 是用户名未注册，注册时 username 是用户名已被注册
export function authFailure(error: unknown, register: boolean): FormError {
  if (!(error instanceof ApiError)) return { message: "连接失败，请稍后重试", field: null }
  if (!register && error.code === CODE_NOT_FOUND) return { message: error.message, field: "username", action: "用这个用户名注册" }
  if (!register && isUnauthorized(error)) return { message: error.message, field: "password" }
  if (register && error.code === CODE_BUSINESS_INVALID) return { message: error.message, field: "username", action: "直接登录" }
  return { message: error.message, field: null }
}

export function AuthForm({ register = false }: { register?: boolean }) {
  const navigate = useNavigate()
  const location = useLocation()
  const client = useQueryClient()
  const login = useLogin()
  const signup = useRegister()
  const mutation = register ? signup : login
  // 用户输入账号密码期间静默预取公开城市列表与首页模块，登录后进入首页立即可选城市
  useEffect(() => {
    void client.prefetchQuery({ queryKey: qk.cities, queryFn: api.listCities, staleTime: CITIES_STALE_TIME })
    void import("@/pages/workspace-page").catch(() => {})
  }, [client])
  // 从另一页切换过来时带着已填的用户名与回跳地址，预填后直接输密码
  const prefilled = ((location.state as { username?: string } | null)?.username ?? "").trim()
  const [username, setUsername] = useState(prefilled)
  const [password, setPassword] = useState("")
  const [visible, setVisible] = useState(false)
  const [error, setError] = useState<FormError | null>(null)
  const [submitted, setSubmitted] = useState(false)
  const usernameRef = useRef<HTMLInputElement>(null)
  const passwordRef = useRef<HTMLInputElement>(null)
  const params = new URLSearchParams(location.search)
  const candidate = params.get("from") ?? (location.state as { from?: string } | null)?.from ?? "/"
  const from = candidate.startsWith("/") && !candidate.startsWith("//") ? candidate : "/"
  const trimmedUsername = username.trim()
  const switchState = { from, username: trimmedUsername }
  // 注册页校验用户名格式与密码强度；登录页只在提交时按序校验，编辑输入立即清除错误，不在打字途中闪红
  const registerUsernameProblem = usernameProblem(trimmedUsername)
  const registerUsernameValid = registerUsernameProblem === null
  const feedback = passwordFeedback(password, trimmedUsername, submitted)
  const registerPasswordValid = feedback.strength !== undefined
  // 注册页提交时格式不对的提示与 error 不会同时出现：每次提交先清空 error，格式不对就不发请求
  const usernameErrorText = register && submitted && !registerUsernameValid ? registerUsernameProblem : error?.field === "username" ? error.message : null
  const passwordErrorText = error?.field === "password" ? error.message : null
  const hasUsernameError = usernameErrorText !== null
  const hasPasswordError = passwordErrorText !== null
  // 错误说明渲染出来后再聚焦，读屏才能连同说明一起读出；请求期间 fieldset 禁用、输入框无法聚焦，等请求结束再聚焦
  useEffect(() => {
    if (!error || mutation.isPending) return
    if (error.field === "password") passwordRef.current?.focus()
    if (error.field === "username") usernameRef.current?.focus()
  }, [error, mutation.isPending])
  async function submit(event: React.FormEvent) {
    event.preventDefault()
    if (trimmedUsername !== username) setUsername(trimmedUsername)
    setError(null)
    if (!register) {
      const problem = validateLogin(trimmedUsername, password)
      if (problem) {
        setError(problem)
        return
      }
    } else {
      if (!registerUsernameValid || !registerPasswordValid) {
        setSubmitted(true)
        requestAnimationFrame(() => (registerUsernameValid ? passwordRef : usernameRef).current?.focus())
        return
      }
      // 本地校验通过后再进服务端请求，若服务端报用户名已存在，用户退格重输时不再闪出提交态格式红字
      setSubmitted(false)
    }
    try {
      // 注册成功即已登录，与登录一样直接回到来源页
      await mutation.mutateAsync({ username: trimmedUsername, password })
      navigate(from, { replace: true })
    } catch (value) {
      const failure = authFailure(value, register)
      // 密码错误时清空密码方便重输；用户名未注册多半是打错字，保留密码
      if (failure.field === "password") setPassword("")
      setError(failure)
    }
  }
  return <main className="auth-layout">
    <div className="auth-theme"><ThemeToggle /></div>
    <div className="auth-card">
    <section className="auth-story"><Brand /><div className="auth-story-copy"><p className="overline tagline"><span>少带多余</span><span>不漏必需</span></p><h2>AI 行李规划<br />出发不漏带</h2><p>填好出行信息，得到一份<br />附官方依据的行李清单。</p></div><PackingShowcase /><div className="auth-proof"><span><ShieldCheck className="icon" /> 运输规则附来源</span><span>清单随时保存与调整</span></div></section>
    <section className="auth-main">
      <form className="auth-form" onSubmit={submit} noValidate aria-busy={mutation.isPending}>
        <div className="auth-form-head">
          <div><h1>{register ? "创建你的账号" : "欢迎回来"}</h1><p>{register ? "注册后即可生成并保存行李计划" : "登录后继续准备你的行李计划"}</p></div>
          <nav className="auth-switch" aria-label="登录或注册">
            <Link to="/login" state={switchState} aria-current={register ? undefined : "page"}>登录</Link>
            <Link to="/register" state={switchState} aria-current={register ? "page" : undefined}>注册</Link>
          </nav>
        </div>
        {!register && params.get("reason") && <div className="alert warn" role="status">登录状态已失效，请重新登录后继续。</div>}
        <fieldset disabled={mutation.isPending}>
          <div className="field">
            <label htmlFor="username">用户名</label>
            <span className="input-icon-wrap">
              <UserRound aria-hidden="true" className="field-icon" />
              <input id="username" ref={usernameRef} autoComplete="username" maxLength={register ? 24 : 64} value={username} onBlur={() => { if (trimmedUsername !== username) setUsername(trimmedUsername) }} onChange={event => { setUsername(event.target.value); setError(null) }} aria-invalid={hasUsernameError || undefined} aria-describedby={hasUsernameError ? "username-error" : register ? "username-hint" : undefined} />
            </span>
            {hasUsernameError ? (
              <span className="field-error" id="username-error" role="alert">
                <AlertCircle aria-hidden="true" className="icon" />
                <span>{usernameErrorText}{error?.action && <Link className="field-error-action" to={register ? "/login" : "/register"} state={switchState}>{error.action}</Link>}</span>
              </span>
            ) : (
              register && <span className="hint" id="username-hint">字母开头，4–20 位，可含数字和下划线</span>
            )}
          </div>
          <div className="field">
            <label htmlFor="password">密码</label>
            <span className="password-wrap">
              <LockKeyhole aria-hidden="true" className="field-icon" />
              <input id="password" ref={passwordRef} type={visible ? "text" : "password"} autoComplete={register ? "new-password" : "current-password"} autoFocus={!!prefilled} maxLength={register ? 72 : LOGIN_PASSWORD_MAX_LENGTH} value={password} onChange={event => { setPassword(event.target.value); setError(null) }} aria-invalid={(register ? feedback.tone === "error" : hasPasswordError) || undefined} aria-describedby={register ? "password-hint" : hasPasswordError ? "password-error" : undefined} />
              <button type="button" className="btn icon-only" onClick={() => setVisible(!visible)} aria-label={visible ? "隐藏密码" : "显示密码"}>{visible ? <EyeOff className="icon" /> : <Eye className="icon" />}</button>
            </span>
            {register ? <PasswordHint feedback={feedback} /> : hasPasswordError && (
              <span className="field-error" id="password-error" role="alert">
                <AlertCircle aria-hidden="true" className="icon" />
                <span>{passwordErrorText}</span>
              </span>
            )}
          </div>
          {/* 字段相关错误统一归在各自输入框下方；此处只展示断网、限流、账号停用等全局错误 */}
          {error?.field === null && <p className="form-error" id="form-error" role="alert"><AlertCircle aria-hidden="true" className="icon" /><span>{error.message}</span></p>}
          <button className="btn primary wide" disabled={mutation.isPending}>{mutation.isPending ? (register ? "正在创建账号…" : "正在登录…") : register ? "创建账号" : "登录"}</button>
        </fieldset>
        {register && <p className="hint auth-privacy">生成清单和使用清单助手时，你填写的出行信息与对话内容会发送给第三方大模型和天气服务处理。</p>}
      </form>
    </section>
    </div>
  </main>
}
