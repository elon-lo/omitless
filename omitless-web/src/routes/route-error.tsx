import { isRouteErrorResponse, useRouteError } from "react-router-dom"

// 路由级兜底：页面渲染出错或地址不存在时给出中文提示和恢复入口；错误详情 React Router 已打到控制台，不展示给用户
export function RouteError() {
  const error = useRouteError()
  const missing = isRouteErrorResponse(error) && error.status === 404
  // 用整页跳转而不是 Link，顺带清掉可能已损坏的页面缓存
  return (
    <div className="card empty-state" role="alert">
      <h1>{missing ? "页面不存在" : "页面出了点问题"}</h1>
      <p>{missing ? "链接可能有误或已失效。" : "已保存的计划不受影响。请刷新页面重试，仍有问题可以先查看历史计划。"}</p>
      <div className="row">
        {missing
          ? <a className="btn primary" href="/">新建计划</a>
          : <button type="button" className="btn primary" onClick={() => window.location.reload()}>刷新页面</button>}
        <a className="btn" href="/history">查看历史计划</a>
      </div>
    </div>
  )
}
