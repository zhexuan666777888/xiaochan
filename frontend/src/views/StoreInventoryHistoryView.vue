<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount, computed, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
// 按需引入 echarts：全量包会让本页 chunk 超过 1MB，这里只用折线图 + 网格/图例/提示
import * as echarts from 'echarts/core'
import { LineChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import api from '../api'

echarts.use([LineChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer])

const route = useRoute()
const router = useRouter()

const uniqueId = computed(() => route.query.uniqueId as string || '')
const storeName = computed(() => route.query.name as string || '门店')
const historyScope = computed(() => ({
  locationId: route.query.locationId || undefined,
  storeType: route.query.storeType || undefined,
}))

const loading = ref(true)
const profileLoading = ref(true)
const profileData = ref<any>(null)
const chartRef = ref<HTMLElement | null>(null)
let chartInstance: echarts.EChartsType | null = null

async function fetchProfile() {
  profileLoading.value = true
  try {
    const response = await api.get(`/api/schedule/profile/${encodeURIComponent(uniqueId.value)}`, { ...historyScope.value, days: 7 })
    if (response.data.success) {
      profileData.value = response.data.data
    }
  } catch {
    // ignore
  } finally {
    profileLoading.value = false
  }
}

async function fetchData() {
  loading.value = true
  fetchProfile()
  try {
    const response = await api.get(`/api/store-inventory-history/${encodeURIComponent(uniqueId.value)}`, historyScope.value)
    if (response.data.success) {
      const data = response.data.data || []
      loading.value = false
      await nextTick()
      chartDataCache = data
      renderChart(data)
      return
    }
  } catch {
    // ignore
  }
  loading.value = false
}

/** 最近一次成功拉取的图表数据，转屏跨断点重渲染时复用 */
let chartDataCache: any[] | null = null

function renderChart(data: any[]) {
  if (!chartRef.value) return

  if (!chartInstance) {
    chartInstance = echarts.init(chartRef.value)
  }

  // 窄屏（手机竖屏）压缩图表：字号/图例/旋转都换小屏参数
  const isNarrow = window.innerWidth < 768
  const axisFontSize = isNarrow ? 10 : 12
  lastNarrowState = isNarrow

  // 不同满减档位可能共用编号，避免把它们拼成同一条补货曲线。
  const groupMap = new Map<string, { id: string; name: string; items: any[] }>()
  for (const item of data) {
    const key = JSON.stringify([item.storeType, item.skuId, item.skuName])
    if (!groupMap.has(key)) {
      groupMap.set(key, { id: key, name: item.skuName || item.skuId || '默认活动', items: [] })
    }
    groupMap.get(key)!.items.push(item)
  }

  // 同名不同 sku_id 时图例会重名导致只显示一条，这里追加后缀去重
  const nameCount = new Map<string, number>()
  for (const g of groupMap.values()) {
    nameCount.set(g.name, (nameCount.get(g.name) || 0) + 1)
  }
  const usedNames = new Set<string>()
  for (const g of groupMap.values()) {
    if ((nameCount.get(g.name) || 0) > 1) {
      let n = 0
      let disambiguated = ''
      do {
        n++
        disambiguated = `${g.name}(#${n})`
      } while (usedNames.has(disambiguated))
      g.name = disambiguated
    }
    usedNames.add(g.name)
  }

  // 收集所有不重复的时间点并排序，作为统一横轴
  const timeSet = new Set<string>()
  for (const item of data) {
    if (item.createTime) {
      timeSet.add(item.createTime)
    }
  }
  const times = Array.from(timeSet).sort()

  const colors = ['#4f6ef7', '#10b981', '#f59e0b', '#ef4444', '#8b5cf6', '#ec4899', '#06b6d4', '#f97316']

  const series: any[] = []
  let colorIndex = 0
  for (const [, group] of groupMap) {
    const inventoryMap = new Map<string, number>()
    for (const item of group.items) {
      inventoryMap.set(item.createTime, item.inventory)
    }
    const color = colors[colorIndex % colors.length]
    series.push({
      name: group.name,
      data: times.map(t => inventoryMap.get(t) ?? null),
      type: 'line',
      smooth: true,
      symbol: times.length > 20 ? 'none' : 'circle',
      symbolSize: 6,
      lineStyle: {
        color,
        width: 2,
      },
      itemStyle: {
        color,
      },
      areaStyle: {
        color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
          { offset: 0, color: color + '33' },
          { offset: 1, color: color + '05' },
        ]),
      },
    })
    colorIndex++
  }

  chartInstance.setOption({
    tooltip: {
      trigger: 'axis',
    },
    legend: {
      top: 0,
      data: [...groupMap.values()].map(g => g.name),
      textStyle: { fontSize: isNarrow ? 10 : 12 },
      itemWidth: isNarrow ? 14 : 25,
      itemHeight: isNarrow ? 8 : 14,
    },
    grid: {
      left: '3%',
      right: '4%',
      bottom: '3%',
      top: isNarrow ? '18%' : '10%',
      containLabel: true,
    },
    xAxis: {
      type: 'category',
      data: times,
      boundaryGap: false,
      axisLabel: {
        rotate: times.length > (isNarrow ? 6 : 10) ? 45 : 0,
        fontSize: axisFontSize,
        color: '#6b7280',
        hideOverlap: true,
      },
      axisLine: {
        lineStyle: { color: '#e5e7eb' },
      },
    },
    yAxis: {
      type: 'value',
      name: '库存',
      minInterval: 1,
      axisLabel: {
        fontSize: axisFontSize,
        color: '#6b7280',
      },
      splitLine: {
        lineStyle: { color: '#f3f4f6' },
      },
    },
    series,
  }, true)
}

/** 记录上次渲染时的窄屏状态，转屏/跨断点时整体重渲染而不是只 resize */
let lastNarrowState: boolean | null = null

function goBack() {
  router.back()
}

function handleResize() {
  const isNarrow = window.innerWidth < 768
  if (lastNarrowState !== null && isNarrow !== lastNarrowState) {
    lastNarrowState = isNarrow
    if (chartDataCache) {
      renderChart(chartDataCache)
    }
    return
  }
  chartInstance?.resize()
}

onMounted(async () => {
  await fetchData()
  window.addEventListener('resize', handleResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
  chartInstance?.dispose()
})
</script>

<template>
  <div class="inventory-page">
    <!-- Header -->
    <div class="page-header">
      <div class="back-btn" @click="goBack">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="20" height="20">
          <polyline points="15 18 9 12 15 6"/>
        </svg>
      </div>
      <div class="header-title">
        <span class="title-text">{{ storeName }}</span>
        <span class="title-sub">库存折线图</span>
      </div>
    </div>

    <!-- 智能放单规律与抢单预测看板 -->
    <div v-if="profileData" class="profile-card">
      <div class="profile-header">
        <div class="profile-badge-title">
          <span class="sparkle-icon">⚡</span>
          <span class="profile-main-title">AI 放单时间预测与抢单分析</span>
        </div>
        <span :class="['difficulty-tag', 'diff-' + (profileData.difficulty || 'UNKNOWN').toLowerCase()]">
          {{ profileData.difficultyDesc }}
        </span>
      </div>

      <div class="profile-body">
        <div class="profile-item">
          <span class="item-label">预计每日开抢时间：</span>
          <div class="time-tags">
            <template v-if="profileData.predictedTimes && profileData.predictedTimes.length > 0">
              <span v-for="t in profileData.predictedTimes" :key="t" class="time-tag">
                ⏰ {{ t }}
              </span>
            </template>
            <span v-else class="text-hint">样本采集中，暂无集中放单时间</span>
          </div>
        </div>

        <div class="profile-stats">
          <div class="stat-box">
            <span class="stat-val">{{ profileData.avgStockoutMinutes ? profileData.avgStockoutMinutes + '分钟' : '充裕/平缓' }}</span>
            <span class="stat-lbl">平均抢光耗时</span>
          </div>
          <div class="stat-box">
            <span class="stat-val">{{ profileData.totalRestockCount || 0 }} 次</span>
            <span class="stat-lbl">监测到补货放单</span>
          </div>
          <div class="stat-box">
            <span class="stat-val highlight">提前 {{ profileData.recommendAdvanceNoticeMinutes || 5 }} 分钟</span>
            <span class="stat-lbl">建议准备提醒</span>
          </div>
        </div>

        <!-- 最近补单事件简报 -->
        <div v-if="profileData.recentEvents && profileData.recentEvents.length > 0" class="recent-events">
          <div class="recent-title">最近放单记录：</div>
          <div class="event-chips">
            <div v-for="(ev, idx) in profileData.recentEvents.slice(0, 3)" :key="idx" class="event-chip">
              <span class="ev-time">{{ ev.timeOfDay }}</span>
              <span class="ev-amount">+{{ ev.restockAmount }} 份</span>
              <span v-if="ev.stockoutDurationMinutes" class="ev-duration">({{ ev.stockoutDurationMinutes }}分钟抢完)</span>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- Chart area -->
    <div class="chart-container">
      <div class="chart-header">
        <span class="chart-title">历史库存波动折线图</span>
      </div>
      <div v-if="loading" class="chart-loading">
        <div class="loading-dots">
          <span></span><span></span><span></span>
        </div>
        <span>加载中</span>
      </div>
      <div v-else ref="chartRef" class="chart"></div>
    </div>
  </div>
</template>

<style lang="scss" scoped>
$primary: #007aff;
$text-primary: #1a1a2e;
$text-secondary: #6b7280;
$text-hint: #9ca3af;
$bg: #f5f6fa;
$card-bg: #ffffff;
$radius-md: 12px;
$radius-lg: 16px;

.inventory-page {
  padding-bottom: calc(20px + env(safe-area-inset-bottom));
}

// ============================================
// Header
// ============================================
.page-header {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.66) 0%, rgba(241, 245, 249, 0.54) 100%);
  backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  -webkit-backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  border-radius: 22px;
  margin-bottom: 16px;
  border: 1px solid rgba(255, 255, 255, 0.84);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.07),
    0 18px 36px -12px rgba(15, 23, 42, 0.16),
    inset 0 1px 0 rgba(255, 255, 255, 0.92);
}

.back-btn {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.72);
  border: 1px solid rgba(255, 255, 255, 0.86);
  box-shadow: 0 2px 6px rgba(15, 23, 42, 0.08), inset 0 1px 0 rgba(255, 255, 255, 0.94);
  color: $text-secondary;
  cursor: pointer;
  flex-shrink: 0;
  transition: all 0.2s;
  -webkit-tap-highlight-color: transparent;

  &:active {
    background: rgba(255, 255, 255, 0.9);
    transform: scale(0.95);
  }
}

.header-title {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.title-text {
  font-size: 16px;
  font-weight: 600;
  color: $text-primary;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.title-sub {
  font-size: 12px;
  color: $text-hint;
}

// ============================================
// Profile Card (AI放单预测与抢单分析)
// ============================================
.profile-card {
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.68) 0%, rgba(241, 245, 249, 0.56) 100%);
  backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  -webkit-backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  border: 1px solid rgba(255, 255, 255, 0.86);
  border-radius: 22px;
  padding: 16px;
  margin-bottom: 16px;
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.07),
    0 20px 42px -12px rgba(15, 23, 42, 0.18),
    0 8px 20px -8px rgba(15, 23, 42, 0.10),
    inset 0 1px 0 rgba(255, 255, 255, 0.94);

  .profile-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    flex-wrap: wrap;
    gap: 8px;
    padding-bottom: 12px;
    border-bottom: 1px solid rgba(15, 23, 42, 0.07);
  }

  .profile-badge-title {
    display: flex;
    align-items: center;
    gap: 6px;

    .sparkle-icon {
      font-size: 18px;
    }

    .profile-main-title {
      font-size: 15px;
      font-weight: 700;
      color: #0f172a;
    }
  }

  .difficulty-tag {
    font-size: 12px;
    font-weight: 600;
    padding: 4px 10px;
    border-radius: 20px;

    &.diff-extreme {
      background: rgba(254, 226, 226, 0.82);
      color: #dc2626;
      border: 1px solid rgba(254, 202, 202, 0.9);
    }

    &.diff-hard {
      background: rgba(254, 243, 199, 0.82);
      color: #d97706;
      border: 1px solid rgba(253, 230, 138, 0.9);
    }

    &.diff-medium {
      background: rgba(254, 243, 199, 0.82);
      color: #b45309;
      border: 1px solid rgba(253, 230, 138, 0.9);
    }

    &.diff-easy {
      background: rgba(220, 252, 231, 0.82);
      color: #15803d;
      border: 1px solid rgba(187, 247, 208, 0.9);
    }

    &.diff-unknown {
      background: rgba(255, 255, 255, 0.65);
      color: #6b7280;
    }
  }

  .profile-body {
    padding-top: 12px;
  }

  .profile-item {
    display: flex;
    align-items: center;
    margin-bottom: 12px;
    flex-wrap: wrap;
    gap: 8px;

    .item-label {
      font-size: 13px;
      color: #4b5563;
      font-weight: 500;
    }

    .time-tags {
      display: flex;
      flex-wrap: wrap;
      gap: 6px;

      .time-tag {
        background: linear-gradient(180deg, #007aff 0%, #0062cc 100%);
        color: #ffffff;
        font-size: 12px;
        font-weight: 600;
        padding: 3px 9px;
        border-radius: 8px;
        box-shadow: 0 3px 8px rgba(0, 122, 255, 0.25), inset 0 1px 0 rgba(255, 255, 255, 0.35);
      }
    }
  }

  .profile-stats {
    display: grid;
    grid-template-columns: repeat(3, 1fr);
    gap: 8px;
    margin-bottom: 12px;

    .stat-box {
      background: rgba(255, 255, 255, 0.56);
      border: 1px solid rgba(255, 255, 255, 0.84);
      box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.9), 0 2px 6px rgba(15, 23, 42, 0.04);
      border-radius: 12px;
      padding: 10px 8px;
      text-align: center;
      display: flex;
      flex-direction: column;
      gap: 4px;

      .stat-val {
        font-size: 14px;
        font-weight: 700;
        color: #111827;

        &.highlight {
          color: #0066cc;
        }
      }

      .stat-lbl {
        font-size: 11px;
        color: #64748b;
      }
    }
  }

  .recent-events {
    background: rgba(255, 255, 255, 0.45);
    border: 1px solid rgba(255, 255, 255, 0.76);
    border-radius: 12px;
    padding: 8px 10px;

    .recent-title {
      font-size: 11px;
      color: #6b7280;
      margin-bottom: 6px;
      font-weight: 600;
    }

    .event-chips {
      display: flex;
      flex-wrap: wrap;
      gap: 6px;

      .event-chip {
        font-size: 11px;
        background: rgba(255, 255, 255, 0.72);
        border: 1px solid rgba(255, 255, 255, 0.86);
        padding: 2px 7px;
        border-radius: 6px;
        display: flex;
        gap: 4px;

        .ev-time {
          font-weight: 600;
          color: #374151;
        }

        .ev-amount {
          color: #059669;
          font-weight: 600;
        }

        .ev-duration {
          color: #dc2626;
        }
      }
    }
  }
}

.chart-container {
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.66) 0%, rgba(241, 245, 249, 0.54) 100%);
  backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  -webkit-backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  border: 1px solid rgba(255, 255, 255, 0.84);
  border-radius: 22px;
  padding: 16px;
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.07),
    0 20px 42px -12px rgba(15, 23, 42, 0.18),
    inset 0 1px 0 rgba(255, 255, 255, 0.92);
}

.chart-header {
  margin-bottom: 10px;

  .chart-title {
    font-size: 14px;
    font-weight: 600;
    color: #374151;
  }
}

.chart {
  width: 100%;
  height: 400px;
}

.chart-loading {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  height: 400px;
  color: $text-hint;
  font-size: 14px;
}

.loading-dots {
  display: flex;
  gap: 5px;

  span {
    width: 8px;
    height: 8px;
    border-radius: 50%;
    background: $primary;
    animation: dot-bounce 1.4s infinite ease-in-out both;

    &:nth-child(1) { animation-delay: -0.32s; }
    &:nth-child(2) { animation-delay: -0.16s; }
  }
}

@keyframes dot-bounce {
  0%, 80%, 100% { transform: scale(0); opacity: 0.5; }
  40% { transform: scale(1); opacity: 1; }
}

// ============================================
// Responsive
// ============================================
@media screen and (min-width: 769px) {
  .chart {
    height: 500px;
  }
  .chart-container {
    padding: 24px;
  }
}
</style>
