import { createRouter, createWebHistory } from 'vue-router'
import { setSessionToken } from '../session'

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    {
      path: '/',
      name: 'home',
      component: () => import('../views/HomeView.vue'),
    },
    {
      path: '/location',
      name: 'location',
      component: () => import('../views/LocationView.vue'),
    },
    {
      path: '/monitor',
      name: 'monitor',
      component: () => import('../views/MonitorConfigView.vue'),
    },
    {
      path: '/notify-history',
      name: 'notify-history',
      component: () => import('../views/NotifyHistoryView.vue'),
    },
    {
      path: '/store-inventory',
      name: 'store-inventory',
      component: () => import('../views/StoreInventoryHistoryView.vue'),
    },
    {
      path: '/tutorial',
      name: 'tutorial',
      component: () => import('../views/TutorialView.vue'),
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('../views/LoginView.vue'),
      meta: { hideNav: true },
    },
    {
      path: '/s/:token/:id',
      name: 'pushed-history',
      component: () => import('../views/PushedHistoryView.vue'),
      meta: { hideNav: true },
    },
  ],
})

// 强制登录：未登录（无 token）只能看登录页；教程页与分享页对游客开放。
// token 失效的精确判定由 axios 401 拦截器兜底（清 token + 跳 /login）。
const PUBLIC_PATH_PREFIXES = ['/login', '/tutorial', '/s/']

router.beforeEach((to) => {
  // 带 token 的书签必须先恢复凭据，再判断受保护页面能否进入。
  const routeToken = to.params.token || to.query.token
  const token = typeof routeToken === 'string' ? routeToken.trim() : ''
  if (token) {
    setSessionToken(token)
  }
  if (Object.prototype.hasOwnProperty.call(to.query, 'token')) {
    const query = { ...to.query }
    delete query.token
    return { path: to.path, query, hash: to.hash, replace: true }
  }

  const path = to.path
  const isPublic = PUBLIC_PATH_PREFIXES.some((p) => path === p || path.startsWith(p))
  if (isPublic) {
    return true
  }
  if (!localStorage.getItem('token')) {
    return { path: '/login', query: to.fullPath !== '/' ? { redirect: to.fullPath } : undefined }
  }
  return true
})

export default router

// 路由变化后同步更新 NavBar 显示状态
router.afterEach((to) => {
  const el = document.getElementById('app')
  if (el) {
    if (to.meta.hideNav) {
      el.setAttribute('data-hide-nav', 'true')
    } else {
      el.removeAttribute('data-hide-nav')
    }
  }
})
