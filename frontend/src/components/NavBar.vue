<script setup lang="ts">
import { ref, onMounted, onUnmounted, computed, inject, nextTick, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Key, Select, User, Message, Unlock, UserFilled, WarningFilled, Ticket, CircleCheckFilled } from '@element-plus/icons-vue'
import api from '../api'
import { captureSession, setSessionToken } from '../session'
import { copyText } from '@/composables/useClipboard'

const route = useRoute()

// 注入认证状态
const authState = inject<{
  isAuthenticated: { value: boolean }
  setAuthenticated: () => void
  waitForAuth: () => Promise<void>
}>('authState')!

const currentPage = computed(() => {
  const name = route.name as string
  return name || 'home'
})

// Token dialog state
const dialogVisible = ref(false)
const activeTab = ref('spt')
const currentToken = ref(localStorage.getItem('token') || 'default_local_token')
const currentUsername = ref(localStorage.getItem('username') || '')
const isCustomToken = computed(() => !!currentToken.value && currentToken.value !== 'default_local_token')
const tokenButtonLabel = computed(() => {
  if (currentUsername.value) {
    return '用户: ' + currentUsername.value
  }
  if (isCustomToken.value) {
    const val = currentToken.value
    return '已登录: ' + (val.length > 8 ? val.substring(0, 8) + '...' : val)
  }
  return '账号 / 渠道绑定'
})

async function loadUserInfo() {
  const requestToken = localStorage.getItem('token')
  try {
    const response = await api.get('/api/user/getUserInfo')
    if (requestToken !== localStorage.getItem('token')) return
    if (response.data?.success && response.data.data) {
      if (response.data.data.username) {
        currentUsername.value = response.data.data.username
        localStorage.setItem('username', response.data.data.username)
      }
    }
  } catch {
    // 忽略
  }
}

function openTokenDialog() {
  const stored = localStorage.getItem('token') || 'default_local_token'
  currentToken.value = stored
  currentUsername.value = localStorage.getItem('username') || ''
  existingForm.value.token = stored === 'default_local_token' ? '' : stored
  showSptForm.value = false
  loadUserInfo()
  loadPushStatus()
  loadWaimaiStatus()
  loadXiaoxiaoStatus()
  dialogVisible.value = true
  nextTick(() => {
    scrollActiveTabIntoView()
  })
}

function handleResetDefaultToken() {
  // 退出登录：清掉本机凭据回登录页
  setSessionToken(null)
  localStorage.removeItem('username')
  dialogVisible.value = false
  ElMessage.success('已退出登录')
  window.location.href = '/login'
}

// Existing token form
const existingFormRef = ref()
const existingForm = ref({ token: '' })
const existingRules = {
  token: [
    { required: true, message: '请输入 Token 值', trigger: 'blur' },
    { min: 1, max: 100, message: 'Token 长度应在 1-100 个字符之间', trigger: 'blur' },
  ],
}
const existingErrorMsg = ref('')
const existingLoading = ref(false)

// Register form
const registerFormRef = ref()
const registerForm = ref({ spt: '', code: '' })
const registerRules = {
  spt: [
    { required: true, message: '请输入以 SPT_ 开头的令牌', trigger: 'blur' },
    {
      validator: (_rule: any, value: string, callback: (e?: Error) => void) => {
        if (!value || !value.trim()) {
          callback(new Error('请输入以 SPT_ 开头的令牌'))
          return
        }
        const trimmed = value.trim()
        if (trimmed.startsWith('UID_')) {
          callback(new Error('您输入的是 UID，极简推送需要以 SPT_ 开头的令牌（见上方二维码）'))
          return
        }
        if (!trimmed.startsWith('SPT_')) {
          callback(new Error('令牌必须以 SPT_ 开头，请微信扫码获取'))
          return
        }
        callback()
      },
      trigger: 'change',
    },
  ],
  code: [
    { required: true, message: '请输入验证码', trigger: 'blur' },
    { min: 4, max: 10, message: '验证码长度应在 4-10 个字符之间', trigger: 'blur' },
  ],
}
const sendingCode = ref(false)
const codeBtnDisabled = ref(false)
const codeBtnText = ref('发送验证码')
const codeCountdown = ref(60)
const registerLoading = ref(false)

// Register success dialog
const registerSuccessDialogVisible = ref(false)
const registeredToken = ref('')
const quickAccessUrl = computed(() => {
  const base = window.location.origin + window.location.pathname + window.location.hash.split('?')[0]
  return base + '?token=' + registeredToken.value
})

function extractAndStoreToken() {
  const urlParams = new URLSearchParams(window.location.search)
  const token = urlParams.get('token')
  if (token) {
    setSessionToken(token)
  }
}

function checkAndShowTokenDialog() {
  const urlParams = new URLSearchParams(window.location.search)
  const urlToken = urlParams.get('token')
  if (urlToken) {
    setSessionToken(urlToken)
    const cleanUrl = window.location.pathname + window.location.hash
    window.history.replaceState({}, '', cleanUrl)
    window.location.reload()
    return
  }
  // 强制登录体系：不再补写 default_local_token——旧逻辑会在路由守卫判定之前
  // 把游客写成"有 token"，导致未登录用户无法被引导到 /login
  authState?.setAuthenticated()
  dialogVisible.value = false
}

async function handleExistingConfirm() {
  const session = captureSession()
  try {
    await existingFormRef.value?.validate()
  } catch {
    return
  }
  if (!session.isCurrent()) return

  const tokenValue = existingForm.value.token.trim()
  if (!tokenValue) {
    existingErrorMsg.value = '请输入 Token 值'
    return
  }

  existingErrorMsg.value = ''
  existingLoading.value = true

  try {
    await api.get('/api/user/getUserInfo', undefined, { headers: { token: tokenValue } })
    existingLoading.value = false
    if (!session.isCurrent()) return
    setSessionToken(tokenValue)
    dialogVisible.value = false
    // 刷新页面
    window.location.reload()
  } catch (error: unknown) {
    existingLoading.value = false
    existingErrorMsg.value =
      (error instanceof Error ? error.message : '') || 'Token 验证失败，请检查 Token 是否正确'
  }
}

async function handleSendCode() {
  const sptValue = registerForm.value.spt ? registerForm.value.spt.trim() : ''
  if (!sptValue) {
    ElMessage.warning('请先输入以 SPT_ 开头的微信推送令牌')
    return
  }
  if (sptValue.startsWith('UID_')) {
    ElMessageBox.alert(
      `<div style="line-height: 1.6;">
        <p style="color: #e6a23c; font-weight: bold; font-size: 15px;">⚠️ 您输入的是 WxPusher 账号 UID，不是极简推送令牌 (SPT)！</p>
        <p style="margin-top: 8px;">极简推送使用的是以 <code>SPT_</code> 开头的个人令牌（无需注册后台应用，扫码即得）。</p>
        <p style="margin-top: 8px;"><b>请使用微信扫描弹窗中的二维码</b>，即可立即获取并复制您的专属 <code>SPT_...</code> 令牌。</p>
      </div>`,
      '格式提示：请使用 SPT 令牌',
      { dangerouslyUseHTMLString: true, confirmButtonText: '我知道了' }
    )
    return
  }
  if (!sptValue.startsWith('SPT_')) {
    ElMessage.warning('SPT 必须以 SPT_ 开头，请微信扫码获取')
    return
  }

  sendingCode.value = true

  try {
    const response = await api.postForm('/api/user/sendSptCode', { spt: sptValue })
    sendingCode.value = false
    if (response.data && response.data.success) {
      ElMessage.success('验证码已发送至微信，请查收')
      startCodeCountdown()
    } else {
      ElMessage.error(response.data?.msg || '发送验证码失败')
    }
  } catch {
    sendingCode.value = false
  }
}

function startCodeCountdown() {
  codeBtnDisabled.value = true
  codeCountdown.value = 60
  codeBtnText.value = codeCountdown.value + 's 后重试'

  const timer = setInterval(() => {
    codeCountdown.value--
    if (codeCountdown.value <= 0) {
      clearInterval(timer)
      codeBtnDisabled.value = false
      codeBtnText.value = '发送验证码'
    } else {
      codeBtnText.value = codeCountdown.value + 's 后重试'
    }
  }, 1000)
}

const showSptForm = ref(false)
const unbindingSpt = ref(false)
async function handleUnbindSpt() {
  const session = captureSession()
  if (!session.token) return
  try {
    await ElMessageBox.confirm('确定要解除当前账号绑定的微信推送吗？解绑后微信将不再接收活动推送。', '解绑确认', {
      confirmButtonText: '确定解绑',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  if (!session.isCurrent()) return
  unbindingSpt.value = true
  try {
    const response = await api.post('/api/user/unbind-spt', undefined, { headers: { token: session.token } })
    if (!session.isCurrent()) return
    if (response.data.success) {
      ElMessage.success('已解除微信推送绑定')
      registerForm.value.spt = ''
      registerForm.value.code = ''
      showSptForm.value = false
      await loadPushStatus()
    }
  } catch {
    // 拦截器已处理错误提示
  } finally {
    unbindingSpt.value = false
  }
}

async function handleRegisterConfirm() {
  const session = captureSession()
  if (!session.token) return
  try {
    await registerFormRef.value?.validate()
  } catch {
    return
  }
  if (!session.isCurrent()) return

  const sptValue = registerForm.value.spt ? registerForm.value.spt.trim() : ''
  const codeValue = registerForm.value.code ? registerForm.value.code.trim() : ''

  if (!sptValue) {
    ElMessage.warning('请输入以 SPT_ 开头的令牌')
    return
  }
  if (sptValue.startsWith('UID_')) {
    ElMessageBox.alert(
      '您输入的是 WxPusher 用户 UID（以 UID_ 开头）。极简推送必须输入以 SPT_ 开头的令牌。请微信扫描二维码获取专属 SPT 令牌！',
      '格式错误',
      { confirmButtonText: '确定' }
    )
    return
  }
  if (!sptValue.startsWith('SPT_')) {
    ElMessage.warning('SPT 必须以 SPT_ 开头，请微信扫码获取')
    return
  }
  if (!codeValue) {
    ElMessage.warning('请输入验证码')
    return
  }

  registerLoading.value = true

  try {
    const response = await api.post('/api/user/bind-spt', { spt: sptValue, code: codeValue }, { headers: { token: session.token } })
    registerLoading.value = false
    if (!session.isCurrent()) return
    if (response.data.success) {
      ElMessage.success('微信推送已成功绑定到当前账号！')
      registerForm.value.code = ''
      registerForm.value.spt = ''
      showSptForm.value = false
      await loadPushStatus()
    }
  } catch {
    registerLoading.value = false
  }
}

function handleRegisterSuccessConfirm() {
  registerSuccessDialogVisible.value = false
  window.location.reload()
}

function copyQuickAccessUrl() {
  // 复制的是快捷访问链接；旧实现复用了「门店名称已复制」的提示文案，已修正
  copyText(quickAccessUrl.value, '链接已复制到剪贴板')
}

// ===== 微信推送绑定状态 =====
// 「监控管理有数据、通知记录也有数据，但微信收不到」几乎都是没绑定以 SPT_ 开头的
// 极简推送令牌导致的（spt 一直是占位值 local_spt）。这里把状态直接摆到导航栏上，
// 用户不用再去猜为什么收不到。
const pushStatus = ref<{
  bound: boolean
  maskedSpt: string | null
  hint: string
  lastSuccess: boolean | null
  lastErrorMsg: string | null
  lastTime: string | null
} | null>(null)
const pushStatusDismissed = ref(false)

const needBindPush = computed(() => !!pushStatus.value && pushStatus.value.bound === false)
const lastPushFailed = computed(() => !!pushStatus.value && pushStatus.value.lastSuccess === false)

async function loadPushStatus() {
  try {
    const response = await api.get('/api/notify-history/push-status')
    if (response.data.success) {
      pushStatus.value = response.data.data
    }
  } catch {
    // 状态查询失败不影响主流程，静默忽略
  }
}

function openBindDialog() {
  activeTab.value = 'spt'
  dialogVisible.value = true
}

// ===== 推送自检 =====
// 监控只在"命中活动"时才推送，命中不了就一直是静默的，用户无法区分
// 「今天没机会」和「推送通道坏了」。自检按钮就是用来把这个不确定性消掉的。
const testPushLoading = ref(false)
const testPushResult = ref<{ success: boolean; message: string; costMs: number | null } | null>(null)

async function handleTestPush() {
  const session = captureSession()
  if (!session.token) return
  testPushLoading.value = true
  testPushResult.value = null
  try {
    const response = await api.post('/api/notify-history/test-push', undefined, { headers: { token: session.token } })
    if (!session.isCurrent()) return
    if (response.data.success) {
      testPushResult.value = response.data.data
      // 自检结果也会写入批次记录，同步刷新状态条上的"最近一次推送"
      await loadPushStatus()
    }
  } catch {
    testPushResult.value = { success: false, message: '自检请求失败，请确认后端服务是否在运行', costMs: null }
  } finally {
    testPushLoading.value = false
  }
}

// ===== 歪麦 token 绑定 =====
// 歪麦接口对匿名请求会间歇性返回 4000010「请登录」，导致歪麦搜索/比例返/满减监控
// 整条渠道掉线。token 需用户从小程序抓包获得（与微信账号一一对应），这里提供
// 粘贴保存 + 立即验证的入口，未配置状态直接摆出来，不再靠猜。
const waimaiForm = ref({ token: '' })
const waimaiStatus = ref<{
  configured: boolean
  maskedToken: string | null
  authError?: boolean
  authErrorMsg?: string | null
} | null>(null)
const waimaiLoading = ref(false)
const waimaiResult = ref<{ verified: boolean; message: string } | null>(null)
let waimaiStatusTimer: number | undefined
// 顶部提示条：已配置但被上游判失效时提示重新获取；本次会话内关闭后不再打扰
const waimaiBannerDismissed = ref(false)
const waimaiAuthFailed = computed(
  () => !!waimaiStatus.value?.configured && !!waimaiStatus.value.authError && !waimaiBannerDismissed.value,
)

async function loadWaimaiStatus() {
  try {
    const response = await api.get('/api/user/waimai-token')
    if (response.data.success) {
      waimaiStatus.value = response.data.data
    }
  } catch {
    // 状态查询失败不影响主流程，静默忽略
  }
}

function openWaimaiTab() {
  activeTab.value = 'waimai'
  openTokenDialog()
}

async function handleWaimaiSave() {
  const session = captureSession()
  if (!session.token) return
  const tokenValue = waimaiForm.value.token.trim()
  if (!tokenValue) {
    ElMessage.warning('请先粘贴从抓包工具复制的 token')
    return
  }
  waimaiLoading.value = true
  waimaiResult.value = null
  try {
    const response = await api.post('/api/user/waimai-token', { token: tokenValue }, { headers: { token: session.token } })
    if (!session.isCurrent()) return
    if (response.data.success) {
      waimaiStatus.value = response.data.data
      waimaiResult.value = {
        verified: !!response.data.data.verified,
        message: response.data.data.message || '已保存',
      }
      waimaiForm.value.token = ''
      ElMessage.success('歪麦 token 已保存')
    } else {
      ElMessage.error(response.data.msg || '保存失败')
    }
  } catch {
    // 拦截器已弹出错误提示
  } finally {
    waimaiLoading.value = false
  }
}

// ============================================
// 晓晓 token 状态与配置
// ============================================
const xiaoxiaoForm = ref({ token: '' })
const xiaoxiaoStatus = ref<{
  configured: boolean
  maskedToken: string | null
  authError?: boolean
  authErrorMsg?: string | null
} | null>(null)
const xiaoxiaoLoading = ref(false)
const xiaoxiaoResult = ref<{ verified: boolean; message: string } | null>(null)
let xiaoxiaoStatusTimer: number | undefined
const xiaoxiaoBannerDismissed = ref(false)
const xiaoxiaoAuthFailed = computed(
  () => !!xiaoxiaoStatus.value?.configured && !!xiaoxiaoStatus.value.authError && !xiaoxiaoBannerDismissed.value,
)

async function loadXiaoxiaoStatus() {
  try {
    const response = await api.get('/api/user/xiaoxiao-token')
    if (response.data.success) {
      xiaoxiaoStatus.value = response.data.data
    }
  } catch {
    // 忽略
  }
}

function openXiaoxiaoTab() {
  activeTab.value = 'xiaoxiao'
  openTokenDialog()
}

async function handleXiaoxiaoSave() {
  const session = captureSession()
  if (!session.token) return
  const tokenValue = xiaoxiaoForm.value.token.trim()
  if (!tokenValue) {
    ElMessage.warning('请先粘贴从抓包工具复制的 xx-token')
    return
  }
  xiaoxiaoLoading.value = true
  xiaoxiaoResult.value = null
  try {
    const response = await api.post('/api/user/xiaoxiao-token', { token: tokenValue }, { headers: { token: session.token } })
    if (!session.isCurrent()) return
    if (response.data.success) {
      xiaoxiaoStatus.value = response.data.data
      xiaoxiaoResult.value = {
        verified: !!response.data.data.verified,
        message: response.data.data.message || '已保存',
      }
      xiaoxiaoForm.value.token = ''
      ElMessage.success('晓晓 token 已保存')
    } else {
      ElMessage.error(response.data.msg || '保存失败')
    }
  } catch {
    // 忽略
  } finally {
    xiaoxiaoLoading.value = false
  }
}

function scrollActiveTabIntoView(tabName?: string) {
  const name = tabName || activeTab.value
  const tabEl = document.getElementById(`tab-${name}`)
  if (tabEl) {
    tabEl.scrollIntoView({ behavior: 'smooth', inline: 'nearest', block: 'nearest' })
  }
}

watch(activeTab, (newTab) => {
  nextTick(() => {
    scrollActiveTabIntoView(newTab)
  })
})

function handleTabsWheel(e: WheelEvent) {
  const target = (e.currentTarget as HTMLElement)?.querySelector('.el-tabs__nav-scroll')
  if (target && Math.abs(e.deltaY) > Math.abs(e.deltaX)) {
    target.scrollLeft += e.deltaY
    e.preventDefault()
  }
}

function handleOpenTokenDialogEvent(e: Event) {
  const customEvent = e as CustomEvent<{ tab?: string }>
  if (customEvent.detail?.tab) {
    activeTab.value = customEvent.detail.tab
  }
  openTokenDialog()
}

// token 失效现在由 axios 拦截器统一静默跳 /login，不再自动弹设置窗。

// 重置当前账号的访问 token：旧 token 立即失效，用于分享链接外泄后的补救
const resetTokenLoading = ref(false)
async function handleResetToken() {
  const session = captureSession()
  if (!session.token) return
  resetTokenLoading.value = true
  try {
    const response = await api.post('/api/user/reset-token', undefined, { headers: { token: session.token } })
    if (!session.isCurrent()) return
    if (response.data.success && response.data.data?.token) {
      setSessionToken(response.data.data.token)
      ElMessage.success('Token 已重置并保存到本机，旧 Token 已全部失效')
      window.location.reload()
    }
  } catch {
    /* 错误已由拦截器统一提示 */
  } finally {
    resetTokenLoading.value = false
  }
}

// 修改密码：验原密码 → 更新新哈希；token 不变，当前设备不用重新登录
const pwdFormRef = ref()
const pwdLoading = ref(false)
const pwdForm = ref({ oldPassword: '', newPassword: '', confirmPassword: '' })
const pwdRules = {
  oldPassword: [{ required: true, message: '请输入原密码', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    { min: 6, max: 64, message: '长度需在 6-64 位之间', trigger: 'blur' },
  ],
  confirmPassword: [
    { required: true, message: '请再输一遍新密码', trigger: 'blur' },
    {
      validator: (_r: unknown, v: string, cb: (e?: Error) => void) => {
        if (v !== pwdForm.value.newPassword) cb(new Error('两次输入的新密码不一致'))
        else cb()
      },
      trigger: 'blur',
    },
  ],
}

async function handleChangePassword() {
  const session = captureSession()
  if (!session.token) return
  try {
    await pwdFormRef.value?.validate()
  } catch {
    return
  }
  if (!session.isCurrent()) return
  pwdLoading.value = true
  try {
    const response = await api.post('/api/user/change-password', {
      oldPassword: pwdForm.value.oldPassword,
      newPassword: pwdForm.value.newPassword,
    }, { headers: { token: session.token } })
    if (!session.isCurrent()) return
    if (response.data.success) {
      ElMessage.success('密码已修改，下次登录请使用新密码')
      pwdForm.value = { oldPassword: '', newPassword: '', confirmPassword: '' }
      pwdFormRef.value?.clearValidate()
    }
  } catch {
    /* 错误已由拦截器统一提示 */
  } finally {
    pwdLoading.value = false
  }
}

onMounted(() => {
  extractAndStoreToken()
  checkAndShowTokenDialog()
  // 未登录（无 token）时不发任何用户态请求：路由守卫即将把游客送进 /login，
  // 挂载窗口期发出的请求只会换来一串 400/401 错误弹窗糊在登录页上
  if (!localStorage.getItem('token')) return
  loadUserInfo()
  loadPushStatus()
  loadWaimaiStatus()
  loadXiaoxiaoStatus()
  // 歪麦与晓晓 token 失效往往发生在用户没开着页面的时候（监控任务失败才暴露），
  // 每 5 分钟刷新一次状态，保证顶部提示条能及时出现
  const pollWhenVisible = (fn: () => void) => () => {
    if (document.hidden || !localStorage.getItem('token')) return
    fn()
  }
  waimaiStatusTimer = window.setInterval(pollWhenVisible(loadWaimaiStatus), 5 * 60 * 1000)
  xiaoxiaoStatusTimer = window.setInterval(pollWhenVisible(loadXiaoxiaoStatus), 5 * 60 * 1000)
  window.addEventListener('open-token-dialog', handleOpenTokenDialogEvent)
})

onUnmounted(() => {
  if (waimaiStatusTimer) {
    window.clearInterval(waimaiStatusTimer)
  }
  if (xiaoxiaoStatusTimer) {
    window.clearInterval(xiaoxiaoStatusTimer)
  }
  window.removeEventListener('open-token-dialog', handleOpenTokenDialogEvent)
})
</script>

<template>
  <nav class="navbar">
    <router-link to="/" class="navbar-brand">
      <span class="ne21-brand-dot" title="实时监控引擎运行中"></span>
      <span>优惠活动平台</span>
      <span class="ne21-brand-kbd">LIQUID GLASS</span>
    </router-link>
    <div class="navbar-nav">
      <router-link to="/" class="nav-link" :class="{ active: currentPage === 'home' }">
        首页
      </router-link>
      <router-link
        to="/location"
        class="nav-link"
        :class="{ active: currentPage === 'location' }"
      >
        地址管理
      </router-link>
      <router-link to="/monitor" class="nav-link" :class="{ active: currentPage === 'monitor' }">
        监控管理
      </router-link>
      <router-link to="/notify-history" class="nav-link" :class="{ active: currentPage === 'notify-history' }">
        通知记录
      </router-link>
      <router-link to="/tutorial" class="nav-link" :class="{ active: currentPage === 'tutorial' }">
        使用教程
      </router-link>

      <!-- 账号与微信推送入口 -->
      <button
        class="nav-token-btn"
        :class="{ 'has-token': isCustomToken }"
        @click="openTokenDialog"
        type="button"
        title="点击配置账号与微信推送 (WxPusher SPT)"
      >
        <el-icon><UserFilled /></el-icon>
        <span class="token-btn-text">{{ tokenButtonLabel }}</span>
      </button>
    </div>
  </nav>

  <!-- 未绑定 / 推送失败提示条：直接回答"监控明明跑了，为什么微信没通知我" -->
  <div
    v-if="!pushStatusDismissed && (needBindPush || lastPushFailed)"
    class="push-status-bar"
  >
    <el-icon class="push-status-icon"><WarningFilled /></el-icon>
    <div class="push-status-text">
      <template v-if="needBindPush">
        <b>尚未绑定微信推送</b>：监控和通知记录都会正常产生，但通知送不到微信。
        请用微信扫码获取以 <code>SPT_</code> 开头的令牌后绑定（<code>UID_</code> 开头的用户ID不能用）。
      </template>
      <template v-else>
        <b>最近一次微信推送失败</b>：{{ pushStatus?.lastErrorMsg || '未知原因' }}
      </template>
      <span v-if="pushStatus?.maskedSpt" class="push-status-mask">当前令牌：{{ pushStatus.maskedSpt }}</span>
    </div>
    <el-button size="small" type="primary" class="push-status-btn" @click="openBindDialog">
      立即绑定
    </el-button>
    <button class="push-status-close" type="button" title="本次忽略" @click="pushStatusDismissed = true">
      ×
    </button>
  </div>

  <!-- 歪麦 token 失效提示条：已配置但上游返回「请登录」，渠道当前不可用 -->
  <div
    v-if="waimaiAuthFailed"
    class="push-status-bar waimai-status-bar"
  >
    <el-icon class="push-status-icon"><WarningFilled /></el-icon>
    <div class="push-status-text">
      <b>歪麦 token 已失效</b>：歪麦渠道（搜索/比例返/满减监控）当前不可用。
      请用抓包工具重新获取 token，或微信打开歪麦小程序后重新复制。
    </div>
    <el-button size="small" type="primary" class="push-status-btn" @click="openWaimaiTab">
      立即更新
    </el-button>
    <button class="push-status-close" type="button" title="本次忽略" @click="waimaiBannerDismissed = true">
      ×
    </button>
  </div>

  <!-- 晓晓 token 失效提示条：已配置但上游返回失效 -->
  <div
    v-if="xiaoxiaoAuthFailed"
    class="push-status-bar waimai-status-bar"
  >
    <el-icon class="push-status-icon"><WarningFilled /></el-icon>
    <div class="push-status-text">
      <b>晓晓 token 已失效</b>：晓晓渠道（返利/门店）当前已无法获取真实数据。
      请用抓包工具重新获取 xx-token 填入设置。
    </div>
    <el-button size="small" type="primary" class="push-status-btn" @click="openXiaoxiaoTab">
      立即更新
    </el-button>
    <button class="push-status-close" type="button" title="本次忽略" @click="xiaoxiaoBannerDismissed = true">
      ×
    </button>
  </div>

  <!-- Token dialog -->
  <el-dialog
    v-model="dialogVisible"
    width="580px"
    :close-on-click-modal="true"
    :close-on-press-escape="true"
    :show-close="true"
    class="token-dialog"
    align-center
  >
    <template #header>
      <div class="dialog-header">
        <div class="dialog-icon">
          <el-icon size="28"><Key /></el-icon>
        </div>
        <h3 class="dialog-title">账号与渠道设置</h3>
        <p class="dialog-subtitle">绑定专属 Token、WxPusher 或各渠道令牌以开启实时监控与返现</p>
      </div>
    </template>

    <div class="dialog-body">
      <!-- 推送自检：随时确认"微信到底收不收得到" -->
      <div class="push-check">
        <div class="push-check-head">
          <span class="push-check-title">微信推送自检</span>
          <span class="push-check-state" :class="{ ok: pushStatus?.bound }">
            {{ pushStatus?.bound ? '已绑定 ' + (pushStatus?.maskedSpt || '') : '未绑定' }}
          </span>
        </div>
        <p class="push-check-desc">
          监控只在命中活动时才会推送，没命中就一直是静默的。点下面的按钮可以立刻确认通道是否正常。
        </p>
        <el-button size="small" :loading="testPushLoading" @click="handleTestPush">
          发送测试消息
        </el-button>
        <div
          v-if="testPushResult"
          class="push-check-result"
          :class="{ fail: !testPushResult.success }"
        >
          {{ testPushResult.success ? '✅ ' : '⚠️ ' }}{{ testPushResult.message }}
          <span v-if="testPushResult.success && testPushResult.costMs">
            （耗时 {{ testPushResult.costMs }}ms）
          </span>
        </div>
      </div>

      <el-tabs v-model="activeTab" class="custom-tabs" @wheel.passive="handleTabsWheel">
        <el-tab-pane name="spt">
          <template #label>
            <span class="tab-label">
              <el-icon><Message /></el-icon>
              微信推送
            </span>
          </template>
          <div class="tab-content">
            <!-- 场景 1：当前账号已绑定微信推送，默认展示清晰的绑定卡片，无需重复输入 -->
            <div v-if="pushStatus?.bound && !showSptForm" class="spt-bound-card">
              <div class="spt-bound-header">
                <el-icon class="spt-bound-icon"><CircleCheckFilled /></el-icon>
                <div>
                  <div class="spt-bound-title">当前账号已成功绑定微信推送</div>
                  <div class="spt-bound-subtitle">已随账号永久生效，换电脑或重新登录均无需再次绑定</div>
                </div>
              </div>
              <div class="spt-bound-details">
                <div class="spt-bound-row">
                  <span class="label">绑定微信号令牌：</span>
                  <span class="val font-mono">{{ pushStatus.maskedSpt || '已绑定' }}</span>
                </div>
                <div class="spt-bound-row">
                  <span class="label">推送服务状态：</span>
                  <span class="val text-success">🟢 正常运行中（满足条件的免单、低价、放单活动将实时推送至该微信）</span>
                </div>
                <div v-if="pushStatus.lastErrorMsg" class="spt-bound-row text-warning">
                  <span class="label">最近推送提示：</span>
                  <span class="val">{{ pushStatus.lastErrorMsg }}</span>
                </div>
              </div>
              <div class="spt-bound-actions">
                <el-button type="primary" plain @click="showSptForm = true">更换绑定的微信号</el-button>
                <el-button type="danger" text :loading="unbindingSpt" @click="handleUnbindSpt">解除绑定</el-button>
              </div>
            </div>

            <!-- 场景 2：未绑定 或 用户主动点击「更换绑定的微信号」 -->
            <div v-else>
              <div v-if="pushStatus?.bound" class="spt-replace-bar">
                <span>当前已绑定 {{ pushStatus.maskedSpt }}，如需更换请重新扫码获取新令牌</span>
                <el-button size="small" text @click="showSptForm = false">取消更换</el-button>
              </div>

              <div class="spt-guide-box">
                <div class="spt-guide-content">
                  <div class="spt-guide-text">
                    <div class="guide-title">
                      <span class="guide-badge">极简推送</span>
                      微信扫码获取个人专属 SPT
                    </div>
                    <ol class="guide-steps">
                      <li>微信【扫一扫】右侧官方二维码</li>
                      <li>微信将直接弹出并显示专属 <b>SPT</b> 令牌</li>
                      <li>复制以 <b>SPT_</b> 开头的令牌填入下方</li>
                    </ol>
                    <div class="spt-uid-warning">
                      ⚠️ <b>切勿输入 UID_ 开头的账号 ID</b>，极简推送必须使用 <b>SPT_</b> 令牌！
                    </div>
                    <a href="https://wxpusher.zjiecode.com/docs/spt.html" target="_blank" class="spt-doc-link">
                      查看官方极简推送说明 ↗
                    </a>
                  </div>
                  <div class="spt-guide-qrcode">
                    <img
                      src="https://wxpusher.zjiecode.com/api/qrcode/RwjGLMOPTYp35zSYQr0HxbCPrV9eU0wKVBXU1D5VVtya0cQXEJWPjqBdW3gKLifS.jpg"
                      alt="微信扫一扫获取 SPT"
                      class="spt-qrcode-img"
                    />
                    <div class="qrcode-label">微信扫码获取 SPT</div>
                  </div>
                </div>
              </div>

              <el-form
                :model="registerForm"
                :rules="registerRules"
                ref="registerFormRef"
                @submit.prevent
                class="custom-form"
                label-position="top"
              >
                <el-form-item prop="spt" label="WxPusher 极简推送令牌 (SPT)">
                  <el-input
                    v-model="registerForm.spt"
                    :placeholder="pushStatus?.maskedSpt ? '已绑定 ' + pushStatus.maskedSpt + '，如需更换请输入新令牌' : '必须以 SPT_ 开头，例如：SPT_xxxxxxxxxxxxxxxxxxxx'"
                    clearable
                    size="large"
                    class="custom-input"
                  >
                    <template #prefix>
                      <el-icon class="input-icon"><User /></el-icon>
                    </template>
                  </el-input>
                </el-form-item>
                <el-form-item prop="code" label="微信收到的 6 位验证码">
                  <div class="code-input-group">
                    <el-input
                      v-model="registerForm.code"
                      placeholder="请输入 6 位验证码"
                      clearable
                      size="large"
                      class="custom-input"
                      @keyup.enter="handleRegisterConfirm"
                    >
                      <template #prefix>
                        <el-icon class="input-icon"><Message /></el-icon>
                      </template>
                    </el-input>
                    <el-button
                      size="large"
                      class="code-btn"
                      @click="handleSendCode"
                      :loading="sendingCode"
                      :disabled="codeBtnDisabled"
                    >
                      {{ codeBtnText }}
                    </el-button>
                  </div>
                </el-form-item>
              </el-form>
              <el-button
                type="primary"
                size="large"
                class="submit-btn"
                @click="handleRegisterConfirm"
                :loading="registerLoading"
              >
                <el-icon v-if="!registerLoading"><Select /></el-icon>
                {{ registerLoading ? '绑定中...' : (pushStatus?.bound ? '确认更换绑定' : '立即绑定到当前账号') }}
              </el-button>
            </div>
          </div>
        </el-tab-pane>

        <el-tab-pane name="waimai">
          <template #label>
            <span class="tab-label">
              <el-icon><Ticket /></el-icon>
              歪麦令牌
            </span>
          </template>
          <div class="tab-content">
            <div class="waimai-status-line">
              <span>当前状态：</span>
              <b v-if="waimaiStatus?.authError" class="waimai-miss">
                已失效（上游提示「请登录」）——渠道当前不可用，请重新抓取 token
              </b>
              <b v-else-if="waimaiStatus?.configured" class="waimai-ok">
                已配置 {{ waimaiStatus?.maskedToken || '' }}
              </b>
              <b v-else class="waimai-miss">
                未配置（匿名请求，渠道可能间歇性提示「请登录」而掉线）
              </b>
            </div>
            <div class="spt-guide-box">
              <div class="spt-guide-content">
                <div class="spt-guide-text">
                  <div class="guide-title">
                    <span class="guide-badge">一次性操作</span>
                    从小程序抓包获取歪麦 token
                  </div>
                  <ol class="guide-steps">
                    <li>电脑微信打开「歪麦霸王餐」小程序</li>
                    <li>
                      开启抓包工具（Reqable / Fiddler 等，需安装并信任其 HTTPS 证书）后进入小程序首页
                    </li>
                    <li>
                      找任意发往 <b>waimaimingtang.com</b> 的请求，复制请求头里的 <b>token</b> 值粘贴到下方
                    </li>
                  </ol>
                  <div class="spt-uid-warning">
                    ⚠️ token 等同你的歪麦登录凭据，请勿泄露给他人；若之后渠道又提示「请登录」，回这里换新 token 即可。
                  </div>
                </div>
              </div>
            </div>

            <el-input
              v-model="waimaiForm.token"
              :placeholder="waimaiStatus?.maskedToken ? '已配置 ' + waimaiStatus.maskedToken + '，如需更换请粘贴新 token' : '粘贴抓包到的 token'"
              clearable
              size="large"
              class="custom-input"
              @keyup.enter="handleWaimaiSave"
            />
            <el-button
              type="primary"
              size="large"
              class="submit-btn waimai-save-btn"
              @click="handleWaimaiSave"
              :loading="waimaiLoading"
            >
              <el-icon v-if="!waimaiLoading"><Select /></el-icon>
              {{ waimaiLoading ? '验证中...' : '保存并验证' }}
            </el-button>
            <div
              v-if="waimaiResult"
              class="push-check-result"
              :class="{ fail: !waimaiResult.verified }"
            >
              {{ waimaiResult.verified ? '✅ ' : '⚠️ ' }}{{ waimaiResult.message }}
            </div>
          </div>
        </el-tab-pane>

        <el-tab-pane name="xiaoxiao">
          <template #label>
            <span class="tab-label">
              <el-icon><Ticket /></el-icon>
              晓晓令牌
            </span>
          </template>
          <div class="tab-content">
            <div class="waimai-status-line">
              <span>当前状态：</span>
              <b v-if="xiaoxiaoStatus?.authError" class="waimai-miss">
                已失效（{{ xiaoxiaoStatus?.authErrorMsg || '上游提示未登录或令牌已过期' }}）——请重新抓包更新 token
              </b>
              <b v-else-if="xiaoxiaoStatus?.configured" class="waimai-ok">
                已配置 {{ xiaoxiaoStatus?.maskedToken || '' }}
              </b>
              <b v-else class="waimai-miss">
                未配置（上游未登录时只返回模拟占位假数据，无法获取真实返利）
              </b>
            </div>
            <div class="spt-guide-box">
              <div class="spt-guide-content">
                <div class="spt-guide-text">
                  <div class="guide-title">
                    <span class="guide-badge">一次性操作</span>
                    从小程序抓包获取晓晓 xx-token
                  </div>
                  <ol class="guide-steps">
                    <li>电脑微信打开「晓晓优选」小程序</li>
                    <li>开启抓包工具（Reqable / Fiddler 等，需安装并信任 HTTPS 证书）后进入小程序首页</li>
                    <li>找任意发往 <b>xxyx-client-api.xiaoxiaoyouxuan.com</b> 的请求，复制请求头里的 <b>xx-token</b> 值粘贴到下方</li>
                  </ol>
                  <div class="spt-uid-warning">
                    ⚠️ 晓晓在未登录状态下只返回通用模拟数据；配置真实 token 即可解锁周边真实商户及比例返现。
                  </div>
                </div>
              </div>
            </div>

            <el-input
              v-model="xiaoxiaoForm.token"
              :placeholder="xiaoxiaoStatus?.maskedToken ? '已配置 ' + xiaoxiaoStatus.maskedToken + '，如需更换请粘贴新 xx-token' : '粘贴抓包到的 xx-token'"
              clearable
              size="large"
              class="custom-input"
              @keyup.enter="handleXiaoxiaoSave"
            />
            <el-button
              type="primary"
              size="large"
              class="submit-btn waimai-save-btn"
              @click="handleXiaoxiaoSave"
              :loading="xiaoxiaoLoading"
            >
              <el-icon v-if="!xiaoxiaoLoading"><Select /></el-icon>
              {{ xiaoxiaoLoading ? '验证中...' : '保存并验证' }}
            </el-button>
            <div
              v-if="xiaoxiaoResult"
              class="push-check-result"
              :class="{ fail: !xiaoxiaoResult.verified }"
            >
              {{ xiaoxiaoResult.verified ? '✅ ' : '⚠️ ' }}{{ xiaoxiaoResult.message }}
            </div>
          </div>
        </el-tab-pane>

        <el-tab-pane name="account">
          <template #label>
            <span class="tab-label">
              <el-icon><UserFilled /></el-icon>
              账号信息
            </span>
          </template>
          <div class="tab-content">
            <div class="current-token-badge">
              <div class="badge-title">当前登录账号：</div>
              <div class="badge-token" style="font-size: 16px; font-weight: bold; color: #1d1d1f; margin-top: 4px;">
                {{ currentUsername || '已登录用户' }}
              </div>
            </div>

            <div class="current-token-badge" style="margin-top: 12px;">
              <div class="badge-title">会话 Token（API 鉴权凭证）：</div>
              <div class="badge-token" style="word-break: break-all; font-family: monospace;">{{ currentToken }}</div>
            </div>

            <div class="btn-group" style="margin-top: 18px;">
              <el-button
                type="danger"
                size="large"
                class="submit-btn"
                @click="handleResetDefaultToken"
              >
                退出当前登录
              </el-button>
            </div>

            <div class="reset-token-row" style="margin-top: 12px;">
              <el-button
                size="small"
                text
                type="warning"
                :loading="resetTokenLoading"
                @click="handleResetToken"
              >
                重置会话 Token（旧凭据立即失效，用于泄露补救）
              </el-button>
            </div>

            <!-- 修改密码：验原密码后更新，token 与登录状态不变 -->
            <div class="pwd-section">
              <div class="badge-title" style="margin: 20px 0 8px;">修改密码：</div>
              <el-form
                ref="pwdFormRef"
                :model="pwdForm"
                :rules="pwdRules"
                label-position="top"
                size="default"
                @submit.prevent
              >
                <el-form-item prop="oldPassword" label="原密码">
                  <el-input
                    v-model="pwdForm.oldPassword"
                    type="password"
                    show-password
                    autocomplete="current-password"
                    placeholder="输入当前密码"
                  />
                </el-form-item>
                <el-form-item prop="newPassword" label="新密码">
                  <el-input
                    v-model="pwdForm.newPassword"
                    type="password"
                    show-password
                    autocomplete="new-password"
                    placeholder="至少 6 位，建议字母+数字组合"
                  />
                </el-form-item>
                <el-form-item prop="confirmPassword" label="确认新密码">
                  <el-input
                    v-model="pwdForm.confirmPassword"
                    type="password"
                    show-password
                    autocomplete="new-password"
                    placeholder="再输一遍"
                    @keyup.enter="handleChangePassword"
                  />
                </el-form-item>
                <el-button
                  type="primary"
                  class="submit-btn"
                  :loading="pwdLoading"
                  @click="handleChangePassword"
                >
                  保存新密码
                </el-button>
              </el-form>
            </div>
          </div>
        </el-tab-pane>
      </el-tabs>
    </div>
  </el-dialog>

  <!-- Register success dialog -->
  <el-dialog
    v-model="registerSuccessDialogVisible"
    width="520px"
    :close-on-click-modal="true"
    :close-on-press-escape="true"
    :show-close="true"
    align-center
  >
    <template #header>
      <div class="dialog-header success-header">
        <div class="dialog-icon">
          <el-icon size="28"><Select /></el-icon>
        </div>
        <h3 class="dialog-title">注册成功</h3>
        <p class="dialog-subtitle">请保存以下信息以便后续使用</p>
      </div>
    </template>

    <div class="success-dialog-body">
      <div class="token-display">
        <label class="token-label">您的 Token</label>
        <div class="token-value-box">
          <code class="token-value">{{ registeredToken }}</code>
        </div>
      </div>

      <div class="token-display">
        <label class="token-label">快速访问链接（免登录）</label>
        <div class="token-value-box url-box">
          <code class="token-value url-value">{{ quickAccessUrl }}</code>
          <el-button size="small" class="copy-btn" @click="copyQuickAccessUrl">
            复制链接
          </el-button>
        </div>
        <p class="token-hint">通过此链接访问页面无需登录，请妥善保管</p>
      </div>

      <el-button
        type="primary"
        size="large"
        class="submit-btn"
        @click="handleRegisterSuccessConfirm"
      >
        <el-icon><Select /></el-icon>
        确定
      </el-button>
    </div>
  </el-dialog>
</template>

<style scoped>
.navbar {
  position: sticky;
  top: 10px;
  z-index: 120;
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.66) 0%, rgba(241, 245, 249, 0.52) 100%);
  backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  -webkit-backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  border-radius: 22px;
  padding: 12px 24px;
  margin-bottom: 18px;
  border: 1px solid rgba(255, 255, 255, 0.80);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.08),
    0 22px 44px -12px rgba(15, 23, 42, 0.22),
    0 10px 24px -8px rgba(15, 23, 42, 0.12),
    inset 0 1px 0 rgba(255, 255, 255, 0.94),
    inset 0 -1px 0 rgba(15, 23, 42, 0.05);
  display: flex;
  justify-content: space-between;
  align-items: center;

  &::after {
    content: '';
    position: absolute;
    left: 22px;
    right: 22px;
    bottom: -1px;
    height: 1px;
    background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.92), transparent);
    pointer-events: none;
  }
}

.navbar-brand {
  font-size: 19px;
  font-weight: 700;
  letter-spacing: -0.01em;
  color: rgba(15, 23, 42, 0.92);
  text-decoration: none;
  display: flex;
  align-items: center;
  gap: 10px;
}

.navbar-brand:hover {
  color: #0071e3;
  text-decoration: none;
}

.ne21-brand-dot {
  position: relative;
  width: 9px;
  height: 9px;
  border-radius: 50%;
  background: #10b981;
  box-shadow: 0 0 0 3px rgba(16, 185, 129, 0.24);
  flex-shrink: 0;
}

.ne21-brand-kbd {
  display: inline-flex;
  align-items: center;
  padding: 3px 8px;
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.4px;
  color: rgba(15, 23, 42, 0.62);
  background: rgba(255, 255, 255, 0.58);
  border: 1px solid rgba(255, 255, 255, 0.78);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.05),
    inset 0 1px 0 rgba(255, 255, 255, 0.85);
  border-radius: 8px;
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  line-height: 1;
}

.navbar-nav {
  display: flex;
  gap: 10px;
  align-items: center;
}

.nav-link {
  color: rgba(15, 23, 42, 0.78);
  text-decoration: none;
  font-size: 14px;
  font-weight: 500;
  padding: 7px 14px;
  border-radius: 12px;
  border: 1px solid transparent;
  transition: all 180ms cubic-bezier(0.22, 1, 0.36, 1);
  display: flex;
  align-items: center;
  gap: 6px;
}

.nav-link:hover {
  color: rgba(15, 23, 42, 0.95);
  background: rgba(255, 255, 255, 0.58);
  border-color: rgba(255, 255, 255, 0.78);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.05),
    inset 0 1px 0 rgba(255, 255, 255, 0.85),
    0 2px 6px rgba(15, 23, 42, 0.06);
  text-decoration: none;
  transform: translateY(-1px);
}

.nav-link.active {
  color: #0066cc;
  background: rgba(255, 255, 255, 0.84);
  border: 1px solid rgba(255, 255, 255, 0.90);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.07),
    inset 0 1px 0 rgba(255, 255, 255, 0.98),
    0 4px 12px -2px rgba(15, 23, 42, 0.16);
  font-weight: 600;
}

.nav-token-btn {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 7px 14px;
  border-radius: 12px;
  font-size: 13.5px;
  font-weight: 600;
  cursor: pointer;
  border: 1px solid rgba(255, 255, 255, 0.82);
  background: rgba(255, 255, 255, 0.76);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.07),
    inset 0 1px 0 rgba(255, 255, 255, 0.95),
    0 4px 10px -2px rgba(15, 23, 42, 0.14);
  color: rgba(15, 23, 42, 0.88);
  transition: all 0.2s ease;
  outline: none;
}

.nav-token-btn:hover {
  background: rgba(255, 255, 255, 0.94);
  color: #0066cc;
  transform: translateY(-1px);
  box-shadow:
    0 0 0 1px rgba(0, 122, 255, 0.18),
    inset 0 1px 0 #ffffff,
    0 6px 14px -2px rgba(15, 23, 42, 0.18);
}

.nav-token-btn.has-token {
  background: linear-gradient(180deg, rgba(236, 253, 245, 0.82) 0%, rgba(209, 250, 229, 0.65) 100%);
  border-color: rgba(255, 255, 255, 0.88);
  color: #047857;
  box-shadow:
    0 0 0 1px rgba(16, 185, 129, 0.18),
    inset 0 1px 0 rgba(255, 255, 255, 0.92),
    0 4px 10px -2px rgba(16, 185, 129, 0.15);
}

.nav-token-btn.has-token:hover {
  background: linear-gradient(180deg, rgba(209, 250, 229, 0.92) 0%, rgba(167, 243, 208, 0.80) 100%);
  color: #065f46;
  transform: translateY(-1px);
}

.current-token-badge {
  background: #f0fdf4;
  border: 1px solid #bbf7d0;
  border-radius: 10px;
  padding: 10px 14px;
  margin-bottom: 16px;
}

.current-token-badge.default-mode {
  background: #f8fafc;
  border-color: #e2e8f0;
}

.badge-title {
  font-size: 13px;
  font-weight: 600;
  color: #1e293b;
}

.badge-token {
  font-family: 'Courier New', monospace;
  color: #16a34a;
  font-size: 14px;
  margin-top: 4px;
  word-break: break-all;
}

.badge-desc {
  font-size: 12px;
  color: #64748b;
  margin-top: 4px;
}

.btn-group {
  display: flex;
  gap: 12px;
  margin-top: 8px;
}

.pwd-section {
  margin-top: 6px;
  padding-top: 14px;
  border-top: 1px solid #f0f2f5;

  .el-form-item {
    margin-bottom: 12px;
  }
}

.reset-token-row {
  display: flex;
  justify-content: center;
  margin-top: 10px;

  .el-button + .el-button {    margin-left: 0;
  }
}

.reset-btn {
  height: 48px;
  border-radius: 12px;
  font-size: 15px;
  border-color: #dcdfe6;
}

.reset-btn:hover {
  color: #f56c6c;
  border-color: #fde2e2;
  background-color: #fef0f0;
}

.spt-guide-box {
  background: #f5f9ff;
  border: 1px solid #cfe4ff;
  border-radius: 12px;
  padding: 14px 16px;
  margin-bottom: 16px;
}

.spt-guide-content {
  display: flex;
  align-items: center;
  gap: 14px;
}

.spt-guide-text {
  flex: 1;
}

.guide-title {
  font-size: 13px;
  font-weight: 600;
  color: #0066cc;
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
}

.guide-badge {
  background: #007aff;
  color: #fff;
  font-size: 11px;
  padding: 1px 6px;
  border-radius: 4px;
}

.guide-steps {
  margin: 0;
  padding-left: 18px;
  font-size: 12px;
  color: #0066cc;
  line-height: 1.6;
}

.guide-steps b {
  color: #0066cc;
}

.spt-uid-warning {
  margin-top: 8px;
  font-size: 12px;
  color: #b45309;
  background: #fef3c7;
  padding: 5px 8px;
  border-radius: 6px;
  border: 1px solid #fde68a;
  line-height: 1.4;
}

.spt-doc-link {
  display: inline-block;
  margin-top: 6px;
  font-size: 12px;
  color: #0066cc;
  text-decoration: underline;
}

.spt-doc-link:hover {
  color: #0066cc;
}

.spt-guide-qrcode {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  background: #fff;
  padding: 8px;
  border-radius: 10px;
  border: 1px solid #cfe4ff;
  box-shadow: 0 2px 6px rgba(0, 122, 255, 0.1);
  flex-shrink: 0;
}

.spt-qrcode-img {
  width: 96px;
  height: 96px;
  border-radius: 6px;
  display: block;
}

.qrcode-label {
  font-size: 11px;
  color: #64748b;
  margin-top: 4px;
  text-align: center;
  white-space: nowrap;
}

/* Dialog Styles */
.token-dialog :deep(.el-dialog) {
  border-radius: 20px;
  overflow: hidden;
  box-shadow: 0 25px 50px -12px rgba(0, 0, 0, 0.25);
  border: none;
}

.token-dialog :deep(.el-dialog__header) {
  padding: 0;
  margin: 0;
}

.token-dialog :deep(.el-dialog__body) {
  padding: 0;
}

.dialog-header {
  position: relative;
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.76) 0%, rgba(248, 250, 252, 0.42) 100%);
  border-bottom: 1px solid rgba(15, 23, 42, 0.07);
  padding: 24px 24px 18px;
  text-align: center;

  &::after {
    content: '';
    position: absolute;
    left: 20px;
    right: 20px;
    bottom: -1px;
    height: 1px;
    background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.9), transparent);
    pointer-events: none;
  }
}

.dialog-icon {
  width: 52px;
  height: 52px;
  background: rgba(255, 255, 255, 0.65);
  border: 1px solid rgba(255, 255, 255, 0.85);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.06),
    inset 0 1px 0 rgba(255, 255, 255, 0.95),
    0 4px 10px -2px rgba(15, 23, 42, 0.12);
  border-radius: 16px;
  display: flex;
  align-items: center;
  justify-content: center;
  margin: 0 auto 12px;
}

.dialog-icon .el-icon {
  color: #007aff;
}

.dialog-title {
  color: rgba(15, 23, 42, 0.92);
  font-size: 20px;
  font-weight: 700;
  margin: 0 0 6px;
}

.dialog-subtitle {
  color: rgba(15, 23, 42, 0.64);
  font-size: 13px;
  margin: 0;
}

.dialog-body {
  padding: 20px 24px 24px;
  background: transparent;
}

.custom-tabs :deep(.el-tabs__header) {
  margin-bottom: 18px;
  position: relative;
}

.custom-tabs :deep(.el-tabs__nav-wrap) {
  background: rgba(255, 255, 255, 0.48);
  border: 1px solid rgba(255, 255, 255, 0.74);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.05),
    inset 0 1px 0 rgba(255, 255, 255, 0.78);
  border-radius: 14px;
  padding: 4px;
  position: relative;
}

.custom-tabs :deep(.el-tabs__nav-wrap::after) {
  display: none !important;
}

/* 核心：横向平滑滚动与触控滑动，支持鼠标滚轮与滑动手势 */
.custom-tabs :deep(.el-tabs__nav-scroll) {
  padding: 0;
  overflow-x: auto !important;
  overflow-y: hidden !important;
  scroll-behavior: smooth;
  -webkit-overflow-scrolling: touch;
  scrollbar-width: none; /* Firefox */
  -ms-overflow-style: none; /* IE/Edge */
}

.custom-tabs :deep(.el-tabs__nav-scroll::-webkit-scrollbar) {
  display: none; /* Chrome/Safari */
}

.custom-tabs :deep(.el-tabs__nav) {
  border: none !important;
  display: flex !important;
  flex-wrap: nowrap !important;
  width: 100%;
  min-width: max-content;
  transform: none !important;
  gap: 4px;
}

.custom-tabs :deep(.el-tabs__item) {
  border: none !important;
  padding: 9px 12px;
  font-size: 14px;
  font-weight: 500;
  color: #606266;
  transition: all 0.25s cubic-bezier(0.4, 0, 0.2, 1);
  white-space: nowrap;
  flex: 1 1 0;
  min-width: max-content;
  text-align: center;
  user-select: none;
  cursor: pointer;
  border-radius: 8px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.custom-tabs :deep(.el-tabs__item:hover) {
  color: #0071e3;
  background: rgba(255, 255, 255, 0.6);
}

.custom-tabs :deep(.el-tabs__item.is-active) {
  color: #0071e3;
  background: #ffffff;
  font-weight: 600;
  box-shadow: 0 2px 8px rgba(0, 113, 227, 0.2);
}

.custom-tabs :deep(.el-tabs__active-bar) {
  display: none !important;
}

.custom-tabs :deep(.el-tabs__nav-prev),
.custom-tabs :deep(.el-tabs__nav-next) {
  line-height: 40px;
  font-size: 14px;
  color: #0071e3;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 24px;
}

.tab-label {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
}

.tab-content {
  padding: 8px 0;
}

.tab-desc {
  text-align: center;
  color: #909399;
  font-size: 14px;
  margin: 0 0 24px;
}

.custom-form :deep(.el-form-item) {
  margin-bottom: 20px;
}

.custom-form :deep(.el-form-item__label) {
  font-weight: 500;
  color: #303133;
  padding-bottom: 8px;
}

.custom-input :deep(.el-input__wrapper) {
  border-radius: 10px;
  box-shadow: 0 0 0 1px #dcdfe6 inset;
  padding: 0 15px;
  transition: all 0.3s ease;
}

.custom-input :deep(.el-input__wrapper:hover) {
  box-shadow: 0 0 0 1px #c0c4cc inset;
}

.custom-input :deep(.el-input__wrapper.is-focus) {
  box-shadow: 0 0 0 2px rgba(0, 113, 227, 0.3) inset;
}

.custom-input :deep(.el-input__inner) {
  height: 44px;
  line-height: 44px;
}

.input-icon {
  color: #c0c4cc;
  font-size: 18px;
}

.code-input-group {
  display: flex;
  gap: 12px;
}

.code-input-group .custom-input {
  flex: 1;
}

.code-btn {
  flex-shrink: 0;
  border-radius: 10px;
  padding: 0 20px;
  font-weight: 500;
  background: linear-gradient(180deg, #007aff 0%, #0066e8 100%);
  border: none;
  color: #fff;
  min-width: 110px;
}

.code-btn:hover {
  opacity: 0.9;
}

.code-btn:disabled {
  background: #c0c4cc;
  opacity: 0.6;
}

.submit-btn {
  width: 100%;
  height: 48px;
  border-radius: 12px;
  font-size: 16px;
  font-weight: 600;
  background: linear-gradient(180deg, #007aff 0%, #0066e8 100%);
  border: none;
  margin-top: 8px;
}

.submit-btn:hover {
  opacity: 0.9;
  transform: translateY(-1px);
  box-shadow: 0 4px 12px rgba(0, 122, 255, 0.45);
}

.success-header {
  background: linear-gradient(135deg, #67c23a 0%, #42b883 100%);
}

.success-dialog-body {
  padding: 24px;
}

.token-display {
  margin-bottom: 20px;
}

.token-label {
  display: block;
  font-weight: 600;
  color: #303133;
  margin-bottom: 8px;
  font-size: 14px;
}

.token-value-box {
  background: #f5f7fa;
  border: 1px solid #e4e7ed;
  border-radius: 10px;
  padding: 12px 16px;
  display: flex;
  align-items: center;
  gap: 10px;
}

.token-value {
  font-family: 'Courier New', monospace;
  font-size: 14px;
  color: #303133;
  word-break: break-all;
  flex: 1;
  user-select: all;
}

.url-box {
  flex-wrap: wrap;
}

.url-value {
  font-size: 13px;
  color: #0071e3;
}

.copy-btn {
  flex-shrink: 0;
  border-radius: 6px;
  background: linear-gradient(180deg, #007aff 0%, #0066e8 100%);
  border: none;
  color: #fff;
}

.copy-btn:hover {
  opacity: 0.9;
}

.token-hint {
  color: #909399;
  font-size: 12px;
  margin: 8px 0 0;
}

@media (max-width: 768px) {
  .navbar {
    flex-direction: column;
    gap: 10px;
    padding: 12px 16px;
    border-radius: 22px;
    margin-bottom: 12px;
  }

  .navbar-brand {
    font-size: 20px;
  }

  .navbar-nav {
    flex-wrap: wrap;
    justify-content: center;
    gap: 6px 8px;
    width: 100%;
  }

  .nav-link {
    padding: 6px 10px;
    font-size: 14px;
    flex: 0 1 auto;
    text-align: center;
    justify-content: center;
    min-width: 0;
    white-space: nowrap;
  }

  .nav-token-btn {
    flex: 1 1 100%;
    padding: 6px 12px;
    font-size: 13px;
    justify-content: center;
    white-space: nowrap;
  }

  /* 弹窗宽度/内边距统一由 global.scss 的移动端 .token-dialog 规则管理 */
  .custom-tabs :deep(.el-tabs__item) {
    padding: 8px 10px;
    font-size: 13px;
  }

  .dialog-header {
    padding: 20px 16px;
  }

  .dialog-title {
    font-size: 18px;
  }

  .dialog-subtitle {
    font-size: 13px;
  }

  .dialog-body {
    padding: 16px;
  }

  .code-input-group {
    flex-direction: column;
    gap: 8px;
  }

  .code-btn {
    width: 100%;
    min-width: auto;
  }
}

/* ===== 推送自检 ===== */
.push-check {
  margin-bottom: 14px;
  padding: 12px 14px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
}

.push-check-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}

.push-check-title {
  font-size: 13px;
  font-weight: 700;
  color: #1e293b;
}

.push-check-state {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  color: #b45309;
  background: #fef3c7;

  &.ok {
    color: #15803d;
    background: #dcfce7;
  }
}

.push-check-desc {
  margin: 0 0 10px;
  font-size: 12px;
  line-height: 1.6;
  color: #64748b;
}

.push-check-result {
  margin-top: 10px;
  padding: 8px 10px;
  border-radius: 8px;
  font-size: 12px;
  line-height: 1.6;
  word-break: break-all;
  color: #15803d;
  background: #f0fdf4;

  &.fail {
    color: #b91c1c;
    background: #fef2f2;
  }
}

/* ===== 微信推送状态提示条 ===== */
.push-status-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: -8px 0 20px;
  padding: 12px 16px;
  border-radius: 14px;
  background: #fff7ed;
  border: 1px solid #fed7aa;
  box-shadow: 0 4px 16px rgba(234, 88, 12, 0.08);
  color: #9a3412;
  font-size: 13px;
  line-height: 1.6;
}

.push-status-icon {
  flex-shrink: 0;
  font-size: 20px;
  color: #ea580c;
}

.push-status-text {
  flex: 1;
  min-width: 0;
}

.push-status-text b {
  color: #c2410c;
}

.push-status-text code {
  padding: 1px 5px;
  border-radius: 4px;
  background: rgba(234, 88, 12, 0.12);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
}

.push-status-mask {
  display: inline-block;
  margin-left: 8px;
  color: #b45309;
  opacity: 0.85;
  white-space: nowrap;
}

.push-status-btn {
  flex-shrink: 0;
}

.push-status-close {
  flex-shrink: 0;
  width: 24px;
  height: 24px;
  padding: 0;
  border: none;
  border-radius: 50%;
  background: transparent;
  color: #b45309;
  font-size: 18px;
  line-height: 1;
  cursor: pointer;
  transition: background 0.2s ease;
}

.push-status-close:hover {
  background: rgba(234, 88, 12, 0.15);
}

@media (max-width: 640px) {
  .push-status-bar {
    flex-wrap: wrap;
  }

  .push-status-text {
    flex-basis: 100%;
  }
}

/* ===== 歪麦令牌页签 ===== */
.waimai-status-line {
  font-size: 14px;
  color: #4b5563;
  margin-bottom: 12px;
}

.waimai-status-line .waimai-ok {
  color: #16a34a;
}

.waimai-status-line .waimai-miss {
  color: #dc2626;
}

.waimai-save-btn {
  margin-top: 12px;
  width: 100%;
}

/* 歪麦失效提示条底色与推送提示条区分 */
.waimai-status-bar {
  background: linear-gradient(90deg, #fff7ed, #ffedd5);
  border-color: #fdba74;
}

/* 微信推送已绑定状态卡片 */
.spt-bound-card {
  padding: 20px;
  background: linear-gradient(135deg, #f0fdf4 0%, #ecfdf5 100%);
  border: 1px solid #bbf7d0;
  border-radius: 14px;
  margin-bottom: 16px;
}

.spt-bound-header {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
}

.spt-bound-icon {
  font-size: 28px;
  color: #16a34a;
  flex-shrink: 0;
}

.spt-bound-title {
  font-size: 16px;
  font-weight: 700;
  color: #166534;
}

.spt-bound-subtitle {
  font-size: 12px;
  color: #4b5563;
  margin-top: 2px;
}

.spt-bound-details {
  background: rgba(255, 255, 255, 0.7);
  border-radius: 10px;
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: 13px;
  border: 1px solid rgba(187, 247, 208, 0.6);
}

.spt-bound-row {
  display: flex;
  align-items: baseline;
  line-height: 1.5;
}

.spt-bound-row .label {
  color: #6b7280;
  width: 110px;
  flex-shrink: 0;
}

.spt-bound-row .val {
  color: #1f2937;
  font-weight: 500;
}

.spt-bound-row .font-mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  background: rgba(0, 0, 0, 0.05);
  padding: 2px 6px;
  border-radius: 4px;
  color: #0f766e;
}

.spt-bound-row .text-success {
  color: #15803d;
}

.spt-bound-row.text-warning {
  color: #b45309;
}

.spt-bound-actions {
  display: flex;
  gap: 12px;
  margin-top: 16px;
}

.spt-replace-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  background: #f8fafc;
  padding: 8px 14px;
  border-radius: 8px;
  font-size: 13px;
  color: #64748b;
  margin-bottom: 14px;
  border: 1px solid #e2e8f0;
}
</style>
