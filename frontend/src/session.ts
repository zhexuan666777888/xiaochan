import { readonly, ref } from 'vue'

const currentToken = ref(localStorage.getItem('token') || '')

/** 当前页面的会话状态。跨标签页变化由 App 的 storage 监听同步。 */
export const sessionToken = readonly(currentToken)

export function refreshSessionToken() {
  currentToken.value = localStorage.getItem('token') || ''
}

/** 异步操作只允许提交到发起时的账号；直接读存储以覆盖跨标签页事件尚未派发的窗口。 */
export function captureSession() {
  const token = localStorage.getItem('token')
  return { token, isCurrent: () => localStorage.getItem('token') === token }
}

/** 所有本页登录、令牌重置和退出操作都经过此处，即使路由没有变化也会更新会话。 */
export function setSessionToken(token: string | null) {
  const nextToken = token || ''
  if ((localStorage.getItem('token') || '') !== nextToken) {
    localStorage.removeItem('username')
  }
  if (nextToken) localStorage.setItem('token', nextToken)
  else localStorage.removeItem('token')
  currentToken.value = nextToken
}
