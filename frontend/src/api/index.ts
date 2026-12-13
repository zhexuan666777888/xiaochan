import axios from 'axios'
import { ElMessage } from 'element-plus'
import router from '../router'
import { setSessionToken } from '../session'

function getToken(): string {
  return localStorage.getItem('token') || ''
}

// 验证另一个 token 的请求不代表当前会话，失败时不能把当前账号登出。
const explicitTokenRequests = new WeakSet<object>()

const apiClient = axios.create({
  timeout: 30000,
  headers: {
    'Content-Type': 'application/json',
  },
})

apiClient.interceptors.request.use(
  (config) => {
    const token = getToken()
    if (config.headers.has('token')) {
      if (config.headers.get('token') !== token) explicitTokenRequests.add(config)
    } else if (token) {
      config.headers['token'] = token
    }
    return config
  },
  (error) => {
    return Promise.reject(error)
  },
)

apiClient.interceptors.response.use(
  (response) => {
    const data = response.data
    if (data && data.code !== undefined && data.code !== 200) {
      const errorMsg = data.msg || data.message || '请求失败'
      if (!(response.config as { silent?: boolean }).silent) ElMessage.error(errorMsg)
      return Promise.reject(new Error(errorMsg))
    }
    return response
  },
  (error) => {
    // 后端对业务/校验错误返回真实 400/500，但响应体仍是 BaseResult，
    // 优先取 body 里的可读消息（"参数格式异常"等），避免只显示干巴巴的状态码。
    // 弹窗由拦截器统一负责一次，视图层 catch 不要再重复弹。
    let errorMsg = '网络错误，请稍后重试'
    const data = error.response?.data
    if (data && (data.msg || data.message)) {
      errorMsg = data.msg || data.message
    } else if (error.response) {
      errorMsg = `请求失败: ${error.response.status}`
    } else if (error.message) {
      errorMsg = error.message
    }
    // 401 = 未登录/token 失效。整站数据页：清凭证后静默软跳登录页（登录页顶部
    // 会给温和提示条），不弹错误、不弹设置窗；登录页/分享页只提示一条。
    if (error.response?.status === 401) {
      if (error.config && explicitTokenRequests.has(error.config)) {
        ElMessage.error(errorMsg)
        return Promise.reject(error)
      }
      const requestToken = error.config?.headers?.get('token')
      // 登录或切换账号之后才到达的旧 401，只结束旧请求。
      if (!requestToken || requestToken !== getToken()) {
        return Promise.reject(error)
      }
      setSessionToken(null)
      localStorage.removeItem('username')
      // 清除后同一 token 的其余并发 401 会在上面的匹配检查处结束。
      const { pathname, search } = window.location
      if (pathname.startsWith('/s/')) {
        ElMessage.error('分享链接已失效或已过期')
      } else if (pathname.startsWith('/login') || pathname.startsWith('/tutorial')) {
        ElMessage.error(errorMsg)
      } else {
        const redirect = (pathname + search) !== '/' ? pathname + search : undefined
        router.push({ path: '/login', query: { reason: 'auth', redirect } })
      }
      return Promise.reject(error)
    }
    if (!error.config?.silent) ElMessage.error(errorMsg)
    return Promise.reject(error)
  },
)

const api = {
  get(url: string, params?: Record<string, unknown>, config?: Record<string, unknown>) {
    return apiClient.get(url, { params, ...config })
  },
  post(url: string, data?: unknown, config?: Record<string, unknown>) {
    return apiClient.post(url, data, config)
  },
  put(url: string, data?: unknown, config?: Record<string, unknown>) {
    return apiClient.put(url, data, config)
  },
  delete(url: string, config?: Record<string, unknown>) {
    return apiClient.delete(url, config)
  },
  postForm(url: string, data: Record<string, unknown>, config?: Record<string, unknown>) {
    const formData = new URLSearchParams()
    for (const key in data) {
      if (Object.prototype.hasOwnProperty.call(data, key)) {
        formData.append(key, String(data[key]))
      }
    }
    return apiClient.post(url, formData, {
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      ...config,
    })
  },
}

export default api
