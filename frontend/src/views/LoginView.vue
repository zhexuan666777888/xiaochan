<script setup lang="ts">
import { ref, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import api from '../api'
import { captureSession, setSessionToken } from '../session'

// 强制登录页：未注册/未登录时整站只有这一页（/tutorial 与 /s/ 分享页豁免）。
// 注册 = 用户名 + 密码（门槛最低）；微信推送(SPT)、歪麦/晓晓令牌都是登录后在
// 「账号」弹窗里绑定的东西，不再卡在注册环节。

const router = useRouter()
const route = useRoute()
const mode = ref<'login' | 'register'>('login')

// token 失效被拦截器静默送过来的访客：顶部给一条温和提示，而不是弹错误堆
const authNotice = computed(() => route.query.reason === 'auth')

// 登录成功后回跳来源页（只接受站内路径，防开放重定向）
function goAfterAuth() {
  const target = route.query.redirect
  if (typeof target === 'string' && target.startsWith('/') && !target.startsWith('//')) {
    router.push(target)
  } else {
    router.push('/')
  }
}

const username = ref('')
const password = ref('')
const confirmPassword = ref('')
const submitting = ref(false)

// 老 SPT 注册用户的兜底入口：粘贴专属 token 直接登录
const tokenLoginVisible = ref(false)
const tokenInput = ref('')
const tokenLoading = ref(false)

const canSubmit = computed(() => {
  if (!username.value.trim() || password.value.length < 6) return false
  if (mode.value === 'register' && password.value !== confirmPassword.value) return false
  return true
})

async function submit() {
  if (!canSubmit.value || submitting.value) return
  const session = captureSession()
  submitting.value = true
  try {
    const url = mode.value === 'register' ? '/api/user/register-account' : '/api/user/login'
    const response = await api.post(url, {
      username: username.value.trim(),
      password: password.value,
    })
    if (!session.isCurrent()) return
    if (response.data.success && response.data.data?.token) {
      setSessionToken(response.data.data.token)
      const uname = response.data.data.username || username.value.trim()
      if (uname) {
        localStorage.setItem('username', uname)
      }
      ElMessage.success(mode.value === 'register' ? '注册成功，已自动登录' : '登录成功')
      goAfterAuth()
    }
  } catch {
    /* 错误已由拦截器统一提示 */
  } finally {
    submitting.value = false
  }
}

async function loginByToken() {
  const session = captureSession()
  const token = tokenInput.value.trim()
  if (!token) {
    ElMessage.warning('请输入你的专属 Token')
    return
  }
  tokenLoading.value = true
  try {
    const response = await api.get('/api/user/getUserInfo', undefined, { headers: { token } })
    if (!session.isCurrent()) return
    if (response.data.success) {
      setSessionToken(token)
      if (response.data.data?.username) {
        localStorage.setItem('username', response.data.data.username)
      }
      ElMessage.success('登录成功')
      goAfterAuth()
    }
  } catch {
    /* 错误已由拦截器统一提示 */
  } finally {
    tokenLoading.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <div class="login-card">
      <div v-if="authNotice" class="auth-notice">请先登录，登录后即可正常使用</div>
      <div class="login-head">
        <h1>小蚕惠生活</h1>
        <p>盯活动 · 算价格 · 微信提醒</p>
      </div>

      <!-- 登录 / 注册 切换 -->
      <div class="mode-switch">
        <button type="button" :class="{ active: mode === 'login' }" @click="mode = 'login'">登录</button>
        <button type="button" :class="{ active: mode === 'register' }" @click="mode = 'register'">注册新账号</button>
      </div>

      <form class="login-form" @submit.prevent="submit">
        <input
          v-model="username"
          class="form-input"
          type="text"
          maxlength="20"
          :placeholder="mode === 'register' ? '起个用户名（2-20位，中文/字母/数字）' : '用户名'"
          autocomplete="username"
        />
        <input
          v-model="password"
          class="form-input"
          type="password"
          maxlength="64"
          :placeholder="mode === 'register' ? '设置密码（至少 6 位）' : '密码'"
          :autocomplete="mode === 'register' ? 'new-password' : 'current-password'"
        />
        <input
          v-if="mode === 'register'"
          v-model="confirmPassword"
          class="form-input"
          type="password"
          maxlength="64"
          placeholder="再输一遍密码"
          autocomplete="new-password"
        />
        <button class="submit-btn" type="submit" :disabled="!canSubmit || submitting">
          {{ submitting ? '请稍候…' : (mode === 'register' ? '注册并进入' : '登录') }}
        </button>
      </form>

      <p class="hint">
        {{ mode === 'register'
          ? '注册后可在右上角「账号」里绑定微信推送（SPT）与歪麦/晓晓令牌'
          : '还没有账号？点上方「注册新账号」，10 秒搞定' }}
      </p>

      <!-- 老用户 Token 登录兜底 -->
      <button class="token-toggle" type="button" @click="tokenLoginVisible = !tokenLoginVisible">
        用专属 Token 登录（老用户）{{ tokenLoginVisible ? ' ▲' : ' ▼' }}
      </button>
      <div v-if="tokenLoginVisible" class="token-login">
        <input
          v-model="tokenInput"
          class="form-input"
          type="text"
          placeholder="粘贴你的专属 Token"
          @keyup.enter="loginByToken"
        />
        <button class="token-btn" type="button" :disabled="tokenLoading" @click="loginByToken">
          {{ tokenLoading ? '验证中…' : '验证并登录' }}
        </button>
      </div>

      <router-link to="/tutorial" class="tutorial-link">先看看使用教程 →</router-link>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  min-height: calc(100vh - 40px);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px 0;
}

.login-card {
  width: 100%;
  max-width: 400px;
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.68) 0%, rgba(241, 245, 249, 0.56) 100%);
  backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  -webkit-backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  border-radius: 22px;
  padding: 32px 28px 24px;
  border: 1px solid rgba(255, 255, 255, 0.86);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.08),
    0 24px 48px -12px rgba(15, 23, 42, 0.24),
    0 10px 26px -8px rgba(15, 23, 42, 0.14),
    inset 0 1px 0 rgba(255, 255, 255, 0.94),
    inset 0 -1px 0 rgba(15, 23, 42, 0.05);
}

.login-head {
  text-align: center;
  margin-bottom: 20px;
}

.auth-notice {
  margin-bottom: 16px;
  padding: 10px 14px;
  border-radius: 12px;
  background: rgba(240, 247, 255, 0.72);
  border: 1px solid rgba(0, 122, 255, 0.25);
  color: #0071e3;
  font-size: 13px;
  text-align: center;
}

.login-head h1 {
  font-size: 22px;
  font-weight: 700;
  color: #0f172a;
}

.login-head p {
  margin-top: 4px;
  font-size: 13px;
  color: #64748b;
}

/* 分段切换 */
.mode-switch {
  display: flex;
  gap: 4px;
  padding: 4px;
  background: rgba(15, 23, 42, 0.07);
  border: 1px solid rgba(255, 255, 255, 0.72);
  box-shadow: inset 0 1px 2px rgba(15, 23, 42, 0.06);
  border-radius: 980px;
  margin-bottom: 18px;
}

.mode-switch button {
  flex: 1;
  border: none;
  background: transparent;
  padding: 8px 0;
  border-radius: 980px;
  font-size: 14px;
  font-weight: 500;
  color: #475569;
  cursor: pointer;
  transition: all 200ms ease;
}

.mode-switch button.active {
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.95) 0%, rgba(248, 250, 252, 0.88) 100%);
  color: #0071e3;
  font-weight: 600;
  box-shadow:
    0 2px 8px rgba(15, 23, 42, 0.12),
    inset 0 1px 0 rgba(255, 255, 255, 0.98);
}

.login-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.form-input {
  width: 100%;
  height: 46px;
  padding: 0 14px;
  background: rgba(255, 255, 255, 0.64);
  backdrop-filter: blur(12px);
  -webkit-backdrop-filter: blur(12px);
  border: 1px solid rgba(255, 255, 255, 0.84);
  box-shadow:
    0 1px 2px rgba(15, 23, 42, 0.05),
    0 0 0 1px rgba(15, 23, 42, 0.06),
    inset 0 1px 0 rgba(255, 255, 255, 0.92);
  border-radius: 12px;
  font-size: 15px;
  color: #0f172a;
  outline: none;
  transition: border-color 0.2s, box-shadow 0.2s, background 0.2s;
  box-sizing: border-box;
}

.form-input:focus {
  background: rgba(255, 255, 255, 0.88);
  border-color: rgba(0, 122, 255, 0.55);
  box-shadow: 0 0 0 3px rgba(0, 122, 255, 0.15), inset 0 1px 0 rgba(255, 255, 255, 0.96);
}

.submit-btn {
  height: 46px;
  border: 1px solid rgba(255, 255, 255, 0.35);
  border-radius: 12px;
  background: linear-gradient(180deg, #007aff 0%, #0062cc 100%);
  box-shadow:
    0 8px 20px -4px rgba(0, 122, 255, 0.42),
    inset 0 1px 0 rgba(255, 255, 255, 0.42);
  color: #fff;
  font-size: 16px;
  font-weight: 600;
  cursor: pointer;
  transition: opacity 0.2s, transform 0.1s, box-shadow 0.2s;
}

.submit-btn:active {
  transform: scale(0.98);
}

.submit-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.hint {
  margin: 14px 0 0;
  font-size: 12px;
  line-height: 1.6;
  color: #86868b;
  text-align: center;
}

.token-toggle {
  display: block;
  margin: 16px auto 0;
  border: none;
  background: transparent;
  color: #0071e3;
  font-size: 12px;
  cursor: pointer;
}

.token-login {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-top: 10px;
  padding: 12px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px solid #eef0f3;
}

.token-btn {
  height: 38px;
  border: 1px solid #dcdfe6;
  border-radius: 10px;
  background: #fff;
  color: #0071e3;
  font-size: 14px;
  font-weight: 500;
  cursor: pointer;
}

.tutorial-link {
  display: block;
  margin-top: 16px;
  text-align: center;
  font-size: 13px;
  color: #0071e3;
  text-decoration: none;
}

@media (max-width: 768px) {
  .login-card {
    padding: 26px 20px 20px;
    border-radius: 16px;
  }
}
</style>
