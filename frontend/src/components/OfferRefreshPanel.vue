<script setup lang="ts">
import { computed } from 'vue'
import { offerTime, type RefreshMode, type RefreshStatus } from '../composables/useOfferRefresh'

const props = defineProps<{
  status: RefreshStatus
  saving: boolean
  offline: boolean
  channels?: Record<string, number>
  calculatedAt?: number
}>()
const emit = defineEmits<{ change: [value: RefreshMode] }>()
const labels: Record<RefreshMode, string> = {
  ECO: '省流', STANDARD: '标准', ACTIVE: '高频', AUTO: '饭点加速', OFF: '暂停主动更新',
}
const title = computed(() => {
  const s = props.status
  if (props.offline) return '本机连接中断，显示上次记录'
  if (s.listDenied) return '小蚕列表已暂停'
  if (s.retryAt) return '小蚕暂停至 ' + offerTime(s.retryAt)
  if (s.refreshing) return '正在确认小蚕名额'
  if (!s.confirmedAt) return '小蚕列表尚未完整确认'
  const previous = ['stale', 'partial', 'snapshot', 'none'].includes(s.source)
  return (previous ? '上次完整确认 ' : '小蚕列表确认于 ') + offerTime(s.confirmedAt)
})
const frequency = computed(() => {
  const s = props.status
  if (s.mode === 'OFF') return '已暂停'
  if (!s.windows.length) return '未设置时段'
  if (!s.active) return '时段外'
  return labels[s.mode] + ' · ' + s.plan.listMinutes + ' 分钟'
})
function hour(n: number) {
  return String(n).padStart(2, '0') + ':00'
}
function weekdays(value: string) {
  const days = value?.split(',').map(x => x.trim()).filter(Boolean) ?? []
  if (days.length === 7) return '每天'
  if (days.join() === '1,2,3,4,5') return '周一至周五'
  return days.map(day => '周' + '日一二三四五六日'.charAt(Number(day))).join('、')
}
function due(at?: number) {
  return !at || at <= Date.now() ? '等待下轮检查' : offerTime(at)
}
function choose(event: Event) {
  emit('change', (event.target as HTMLSelectElement).value as RefreshMode)
}
</script>

<template>
  <details class="offer-refresh">
    <summary>
      <svg aria-hidden="true" width="15" height="15" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.5">
        <circle cx="10" cy="10" r="7.5"/><path d="M10 5.5V10l3.5 2" stroke-linecap="round"/>
      </svg>
      <span :class="{ warning: offline || status.listDenied || status.retryAt }">{{ title }}</span>
      <span class="frequency">{{ frequency }}</span>
      <span class="expand">更新设置
        <svg aria-hidden="true" width="13" height="13" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.5"><path d="m4 6 4 4 4-4"/></svg>
      </span>
    </summary>
    <div class="settings">
      <div class="control">
        <label for="offer-frequency">此地址的主动更新</label>
        <select id="offer-frequency" :value="status.mode" :disabled="saving || offline" @change="choose">
          <option v-for="(label, mode) in labels" :value="mode" :key="mode">{{ label }}</option>
        </select>
      </div>
      <p v-if="status.mode === 'OFF'">手动查询和原有提醒继续运行。</p>
      <p v-else>每 {{ status.plan.listMinutes }} 分钟查周边，{{ status.plan.favoriteMinutes }} 分钟补查收藏，{{ status.plan.channelMinutes }} 分钟查其他渠道。</p>
      <p v-if="status.mode === 'AUTO'">10:30–13:30、16:30–20:00 用高频，其余时段用标准。</p>
      <p v-if="!status.windows.length">这个地址还没有启用按时段运行的叠加监控。</p>
      <p v-for="(win,i) in status.windows" :key="i">
        {{ weekdays(win.weeks) }} {{ hour(win.startHour) }}–{{ hour(win.endHour) }}<template v-if="win.intervalMinutes"> · 每 {{ win.intervalMinutes }} 分钟检查提醒</template>
      </p>
      <dl>
        <div><dt>小蚕上次尝试</dt><dd>{{ offerTime(status.attemptedAt) }}</dd></div>
        <div><dt>上次完整确认</dt><dd>{{ offerTime(status.confirmedAt) }}</dd></div>
        <div v-if="status.active"><dt>小蚕下次检查</dt><dd>{{ status.listDenied ? '平台已拒绝请求' : due(status.nextCheckAt) }}</dd></div>
        <div v-if="status.active"><dt>其他渠道下次检查</dt><dd>{{ due(status.nextChannelsAt) }}</dd></div>
        <template v-for="(time, name) in channels" :key="name">
          <div v-if="name !== '小蚕满减'"><dt>{{ name }} 上次确认</dt><dd>{{ offerTime(time) }}</dd></div>
        </template>
        <div v-if="calculatedAt"><dt>叠加计算</dt><dd>{{ offerTime(calculatedAt) }}</dd></div>
        <div><dt>库存或价格变化</dt><dd>{{ offerTime(status.totals.changedAt) }}</dd></div>
      </dl>
      <div class="summary">
        <strong>今日监控发现</strong>
        <span>净付 ≤ 10 元 {{ status.totals.cheapToday }} 家，其中免单 {{ status.totals.freeToday }} 家</span>
      </div>
      <p>此地址已存 {{ status.totals.latestRows }} 个活动档位 · 今天主动检查 {{ status.totals.checksToday }} 次</p>
      <p v-if="status.storage" :class="{ warning: status.storage.backupFailed }">
        本机数据库 <template v-if="status.storage.bytes">{{ (status.storage.bytes / 1048576).toFixed(1) }} MB · </template>
        {{ status.storage.backupFailed ? '最近备份失败' : '上次备份 ' + offerTime(status.storage.lastBackupAt) }}
        <template v-if="status.storage.copies"> · 共 {{ status.storage.copies }} 份</template>
      </p>
    </div>
  </details>
</template>

<style scoped>
.offer-refresh {
  margin: 0 0 12px;
  border: 1px solid #e4e4e5;
  border-radius: 12px;
  background: #fff;
  color: #292929;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
  line-height: 1.55;
}
summary, .control, .expand, .summary, dl div { display: flex; align-items: center; gap: 8px; }
summary { min-height: 42px; padding: 0 14px; list-style: none; cursor: pointer; }
summary::-webkit-details-marker { display: none; }
summary > svg, .frequency, dt, p { color: #626266; }
summary > svg { flex: none; }
.expand { margin-left: auto; gap: 3px; white-space: nowrap; font-weight: 500; }
details[open] .expand svg { transform: rotate(180deg); }
.settings { padding: 12px 14px 14px; border-top: 1px solid #ededee; }
.control { justify-content: space-between; font-weight: 600; }
select { background: #fafafa; border: 1px solid #d7d7d9; border-radius: 8px; padding: 6px 10px; color: #202020; font: inherit; }
summary:focus-visible, select:focus-visible { outline: 2px solid #242424; outline-offset: 2px; border-radius: 8px; }
p { margin: 5px 0 0; }
dl { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 6px 28px; padding: 12px 0; margin: 12px 0; border-block: 1px solid #ededee; }
dl div { justify-content: space-between; }
dd { text-align: right; margin: 0; }
.summary { flex-wrap: wrap; gap: 2px 10px; }
.warning { color: #92500b; }
@media (max-width: 640px) {
  summary { padding: 0 10px; gap: 6px; }
  .frequency { display: none; }
  .offer-refresh { font-size: 12px; }
  dl { grid-template-columns: 1fr; }
  .settings { padding: 12px 10px; }
}
</style>
