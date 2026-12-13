<script setup lang="ts">
import { ref, provide, readonly, watch, computed, onMounted, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import NavBar from './components/NavBar.vue'
import { sessionToken, refreshSessionToken } from './session'

const route = useRoute()
const router = useRouter()
const sessionKey = sessionToken
const isPublicPage = computed(() => route.path === '/login' || route.path === '/tutorial' || route.path.startsWith('/s/'))
// 同一账号保留首页筛选与滚动位置；重新登录或通过链接切换账号时销毁旧缓存。
watch(() => route.fullPath, refreshSessionToken, { flush: 'sync' })

function handleSessionStorage(event: StorageEvent) {
  if (event.storageArea !== localStorage || (event.key !== 'token' && event.key !== null)) return
  refreshSessionToken()
  if (!sessionKey.value && !isPublicPage.value) {
    router.replace({ path: '/login', query: route.fullPath !== '/' ? { redirect: route.fullPath } : undefined })
  }
}

onMounted(() => {
  window.addEventListener('storage', handleSessionStorage)
  refreshSessionToken()
})
onBeforeUnmount(() => window.removeEventListener('storage', handleSessionStorage))

// 认证状态管理。
// 不再默认写入 default_local_token：生产环境（AUTH_LOCAL_MODE=false）下无 token 的访客
// 会被路由守卫引导到 /login，而不是拿着一个必 401 的假 token 到处弹错。
// 本机免登录模式（后端 auth-local-mode=true）下不带 token 请求照样落到机主身份，行为不变。
const isAuthenticated = ref(true)
const authPromise = Promise.resolve()

// 提供给子组件的方法
const setAuthenticated = () => {
  isAuthenticated.value = true
}

// 等待认证完成
const waitForAuth = () => authPromise

// 提供给所有子组件
provide('authState', {
  isAuthenticated: readonly(isAuthenticated),
  setAuthenticated,
  waitForAuth,
})
</script>

<template>
  <div class="container">
    <!-- 分享页（/s/）不挂载 NavBar：旧实现仅 CSS 隐藏，组件仍会发状态请求并跑轮询 -->
    <NavBar v-if="!route.meta.hideNav" :key="sessionKey" />
    <router-view v-slot="{ Component }">
      <transition name="page" mode="out-in">
        <keep-alive :key="sessionKey" include="HomeView">
          <component :is="Component" v-if="sessionKey || isPublicPage" />
        </keep-alive>
      </transition>
    </router-view>
  </div>
</template>

<style scoped>
.container {
  max-width: 1600px;
  margin: 0 auto;
  padding: 20px;
}

@media screen and (max-width: 768px) {
  .container {
    padding: 10px;
  }
}
</style>
