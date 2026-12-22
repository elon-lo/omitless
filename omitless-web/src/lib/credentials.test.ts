import { describe, expect, it } from "vitest"
import { checkPassword, isPasswordTooLong, passwordFeedback, passwordStrength, usernameProblem } from "./credentials"

describe("注册用户名", () => {
  it.each([
    ["", "请输入用户名"],
    ["   ", "请输入用户名"],
    ["1tester", "用户名需以字母开头"],
    ["test-er", "用户名只能包含字母、数字和下划线"],
    ["abc", "用户名需为 4–20 位"],
    ["a".repeat(21), "用户名需为 4–20 位"],
  ])("%s → %s", (username, problem) => {
    expect(usernameProblem(username)).toBe(problem)
  })

  it("字母开头的 4–20 位字母、数字和下划线可以注册，忽略首尾空白", () => {
    expect(usernameProblem("Tester_2026")).toBeNull()
    expect(usernameProblem("  Tester_2026  ")).toBeNull()
  })
})

describe("注册密码", () => {
  it.each(["pack-light-2026", "correcthorsebattery", "行李别漏带了2026", "Tr4vel!ng"])("不限字符组合：%s 通过", password => {
    expect(checkPassword(password, "tester")).toEqual({ length: true, notCommon: true, noUsername: true })
  })

  it.each(["password123", "PASSWORD123", "1qaz2wsx", "woaini1314", "11111111", "12121212", "abcdabcd", "12345678", "87654321", "abcdefgh"])(
    "常见、重复片段与连续字符：%s 被拦截",
    password => {
      expect(checkPassword(password, "tester").notCommon).toBe(false)
    },
  )

  it("不区分大小写地拦截包含用户名的密码，用户名不足 4 位时不查", () => {
    expect(checkPassword("my-tester-2026", "Tester").noUsername).toBe(false)
    expect(checkPassword("my-tes-2026", "tes").noUsername).toBe(true)
  })

  it("长度上限按 UTF-8 字节计算，24 个汉字正好 72 字节", () => {
    expect(isPasswordTooLong("行".repeat(24))).toBe(false)
    expect(isPasswordTooLong("行".repeat(25))).toBe(true)
    expect(isPasswordTooLong("a".repeat(73))).toBe(true)
  })

  it.each([
    ["", false, "idle", 0, "至少 8 位，别用常见密码或用户名"],
    ["", true, "error", 0, "请输入密码"],
    ["1234", false, "progress", 1, "还差 4 位"],
    ["1234", true, "error", 1, "密码至少 8 位，还差 4 位"],
    ["password123", false, "warn", 1, "这个密码太常见，容易被猜到"],
    ["password123", true, "error", 1, "这个密码太常见，容易被猜到"],
    ["tester2026", false, "warn", 1, "密码不能包含用户名"],
    ["travelbag9", false, "fair", 3, "可以使用，再长一些更安全"],
    ["pack-light-2026", false, "strong", 4, "可以使用"],
  ])("反馈：%s（已提交 %s）→ %s", (password, submitted, tone, level, text) => {
    expect(passwordFeedback(password, "tester", submitted)).toMatchObject({ tone, level, text })
  })

  it("输入途中长度不够时先提示还差几位，不提前报“太常见”", () => {
    expect(passwordFeedback("1234567", "tester", false).tone).toBe("progress")
  })

  it("够长或字符种类多为强，其余为一般", () => {
    expect(passwordStrength("pack-light-2026")).toBe("强")
    expect(passwordStrength("Tr4vel!ngs")).toBe("强")
    expect(passwordStrength("travelbag")).toBe("一般")
  })
})
