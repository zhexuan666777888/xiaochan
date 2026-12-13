import { ref } from 'vue'
import api from '../api'

export type RefreshMode = 'ECO' | 'STANDARD' | 'ACTIVE' | 'AUTO' | 'OFF'
export interface RefreshStatus {
  locationId: number
  mode: RefreshMode
  plan: { listMinutes: number; favoriteMinutes: number; channelMinutes: number }
  active: boolean
  windows: { weeks: string; startHour: number; endHour: number; intervalMinutes?: number }[]
  source: string
  confirmedAt?: number
  attemptedAt?: number
  nextCheckAt?: number
  nextChannelsAt?: number
  refreshing: boolean
  listDenied: boolean
  retryAt?: number
  totals: {
    latestRows: number
    confirmedAt?: number
    changedAt?: number
    cheapToday: number
    freeToday: number
    checksToday: number
    lastCheckAt?: number
    lastResult?: string
  }
  storage?: { bytes?: number; lastBackupAt?: number; backupFailed: boolean; copies: number }
}

export function offerTime(value?: number | null) {
  if (!value || !Number.isFinite(value)) return '暂无记录'
  const t = new Date(value)
  const local = t.toTimeString().slice(0, 8)
  return t.toDateString() === new Date().toDateString() ? local : (t.getMonth() + 1) + '/' + t.getDate() + ' ' + local
}

export const silentRead = { silent: true, timeout: 7000 }
type LocalView = {
  locationId: number
  current: () => boolean
  pull: (current: () => boolean) => Promise<void>
  markStale: () => void
}

// 页面只订阅本机已有的数据。只有服务器明确声明支持 localOnly 才允许发起刷新。
export function useOfferRefresh() {
  const status = ref<RefreshStatus | null>(null)
  const offline = ref(false)
  const saving = ref(false)
  let view: LocalView | null = null
  let timer: ReturnType<typeof setTimeout> | undefined
  let revision = 0
  let active = true

  function visible() {
    return active && (typeof document === 'undefined' || !document.hidden)
  }

  function cancel() {
    clearTimeout(timer)
    revision++
  }

  function reset() {
    cancel()
    view = null
    status.value = null
    offline.value = false
    saving.value = false
  }

  async function sync(reload = true) {
    const target = view
    if (!target || !target.current() || !visible() || saving.value) return
    clearTimeout(timer)
    const request = ++revision
    const current = () => request === revision && target === view && target.current() && visible()
    try {
      const response = await api.get('/api/refresh/status', { locationId: target.locationId }, silentRead)
      if (!current()) return
      if (!response.data.success || response.data.data?.locationId !== target.locationId) throw new Error('地址状态不可用')
      // 状态接口先验证本机仍支持这个版本，避免旧服务收到不认识的自动列表请求。
      if (reload) await target.pull(current)
      if (!current()) return
      status.value = response.data.data
      offline.value = false
    } catch {
      if (!current()) return
      offline.value = true
      target.markStale()
    } finally {
      if (current()) timer = setTimeout(() => void sync(), 15_000)
    }
  }

  function follow(capability: unknown, next: LocalView) {
    reset()
    if (String(capability) !== '1' || !next.locationId || !next.current()) return
    view = next
    void sync(false)
  }

  async function changeMode(mode: RefreshMode) {
    const target = view
    if (!target || !target.current() || saving.value || !status.value || mode === status.value.mode) return
    cancel()
    saving.value = true
    try {
      const result = await api.post('/api/refresh/mode', { locationId: target.locationId, mode })
      if (view === target && target.current() && result.data.success && result.data.data?.locationId === target.locationId) {
        status.value = result.data.data
      }
    } catch {
      // 手动修改失败由请求拦截器提示。下次同步重新读取服务端实际值。
    } finally {
      if (view === target) {
        saving.value = false
        if (visible() && target.current()) timer = setTimeout(() => void sync(), 15_000)
      }
    }
  }

  function visibilityChanged() {
    cancel()
    if (visible()) void sync()
  }
  function pause() {
    active = false
    cancel()
  }
  function resume() {
    if (active) return
    active = true
    visibilityChanged()
  }
  return { status, offline, saving, reset, follow, changeMode, visibilityChanged, pause, resume }
}
