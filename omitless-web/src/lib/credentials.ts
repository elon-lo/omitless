import weakPasswordList from "./weak-passwords.txt?raw"

// 注册规则与后端 RegisterDTO、PasswordPolicy 一致；前端先查，用户提交前就能看到哪一项没满足

export const PASSWORD_MIN_LENGTH = 8
// BCrypt 只计算前 72 个字节，按 UTF-8 字节计数，一个汉字占 3 个字节
export const PASSWORD_MAX_BYTES = 72
export const PASSWORD_TOO_LONG = "密码太长了，请缩短一些（一个汉字按 3 个字符计算）"

// 名单内容与仓库根目录 contracts/weak-passwords.txt 一致，跳过空行与 # 开头的说明
export const WEAK_PASSWORDS = new Set(weakPasswordList.split("\n").map(line => line.trim()).filter(line => line && !line.startsWith("#")))

/** 注册用户名不合规时返回原因，合规返回 null；首尾空白在校验前忽略 */
export function usernameProblem(username: string): string | null {
  const trimmed = username.trim()
  if (!trimmed) return "请输入用户名"
  if (!/^[A-Za-z]/.test(trimmed)) return "用户名需以字母开头"
  if (!/^[A-Za-z0-9_]+$/.test(trimmed)) return "用户名只能包含字母、数字和下划线"
  if (trimmed.length < 4 || trimmed.length > 20) return "用户名需为 4–20 位"
  return null
}

export type PasswordChecks = { length: boolean; notCommon: boolean; noUsername: boolean }

/** 注册密码逐项检查，用户名还不完整时不查是否包含用户名 */
export function checkPassword(password: string, username: string): PasswordChecks {
  const lower = password.toLowerCase()
  const name = username.trim().toLowerCase()
  return {
    length: password.length >= PASSWORD_MIN_LENGTH,
    notCommon: password.length > 0 && !WEAK_PASSWORDS.has(lower) && !isRepeated(lower) && !isSequential(lower),
    noUsername: password.length > 0 && (name.length < 4 || !lower.includes(name)),
  }
}

export function isPasswordTooLong(password: string): boolean {
  return new TextEncoder().encode(password).length > PASSWORD_MAX_BYTES
}

/** 强度只作参考，不拦截提交：够长或字符种类多为“强” */
export function passwordStrength(password: string): "一般" | "强" {
  const kinds = [/[a-z]/, /[A-Z]/, /\d/, /[^A-Za-z0-9]/].filter(pattern => pattern.test(password)).length
  return password.length >= 12 || (password.length >= 10 && kinds >= 3) ? "强" : "一般"
}

// 注册密码框下方的一句反馈：idle 输入前，progress 长度还不够，warn 不合规，error 提交时仍不合规，fair/strong 可以使用
export type PasswordFeedback = { tone: "idle" | "progress" | "warn" | "error" | "fair" | "strong"; level: number; text: string; strength?: "一般" | "强" }

/** 只给出当前最需要处理的一条；长度最先查，免得输入途中闪出“太常见”。level 是强度条点亮的段数（共 4 段） */
export function passwordFeedback(password: string, username: string, submitted: boolean): PasswordFeedback {
  const invalid = (text: string): PasswordFeedback => ({ tone: submitted ? "error" : "warn", level: 1, text })
  if (!password) return submitted ? { tone: "error", level: 0, text: "请输入密码" } : { tone: "idle", level: 0, text: `至少 ${PASSWORD_MIN_LENGTH} 位，别用常见密码或用户名` }
  if (isPasswordTooLong(password)) return invalid(PASSWORD_TOO_LONG)
  const checks = checkPassword(password, username)
  const missing = PASSWORD_MIN_LENGTH - password.length
  if (!checks.length) return submitted ? invalid(`密码至少 ${PASSWORD_MIN_LENGTH} 位，还差 ${missing} 位`) : { tone: "progress", level: 1, text: `还差 ${missing} 位` }
  if (!checks.notCommon) return invalid("这个密码太常见，容易被猜到")
  if (!checks.noUsername) return invalid("密码不能包含用户名")
  return passwordStrength(password) === "强"
    ? { tone: "strong", level: 4, text: "可以使用", strength: "强" }
    : { tone: "fair", level: password.length >= 10 ? 3 : 2, text: "可以使用，再长一些更安全", strength: "一般" }
}

// 由不超过 4 个字符的片段重复组成，如 11111111、12121212、abcdabcd
function isRepeated(password: string): boolean {
  for (let unit = 1; unit <= 4; unit++) {
    let i = unit
    while (i < password.length && password[i] === password[i - unit]) i++
    if (password.length > unit && i === password.length) return true
  }
  return false
}

// 整体为连续递增或递减的字符，如 12345678、87654321、abcdefgh
function isSequential(password: string): boolean {
  if (password.length < 2) return false
  const step = password.charCodeAt(1) - password.charCodeAt(0)
  if (Math.abs(step) !== 1) return false
  for (let i = 2; i < password.length; i++) {
    if (password.charCodeAt(i) - password.charCodeAt(i - 1) !== step) return false
  }
  return true
}
