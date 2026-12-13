<script setup lang="ts">
import { ref, reactive, computed, onMounted, onBeforeUnmount, nextTick, inject } from 'vue'
import { ElMessage } from 'element-plus'
import api from '../api'
import { getPlatformName, getPlatformClass, getStoreTypeName } from '@/constants/platform'

const authState = inject<{
  isAuthenticated: { value: boolean }
  setAuthenticated: () => void
  waitForAuth: () => Promise<void>
}>('authState')!

const loading = ref(false)
const searchForm = reactive({
  notifyConfigId: null as number | null,
  notifyType: null as string | null,
  pageNum: 1,
  pageSize: 20,
})
const pagination = reactive({
  currentPage: 1,
  hasNextPage: true,
  isLoadingMore: false,
})

const notifyConfigList = ref<any[]>([])
const locationList = ref<any[]>([])

const notifyTypeOptions = [
  { label: '指定门店', value: 'STORE_ACTIVITY' },
  { label: '最小实付', value: 'MINIMUM_PAY' },
  { label: '关键字', value: 'STORE_KEYWORD' },
]

let scrollObserver: IntersectionObserver | null = null
const loadMoreTrigger = ref<HTMLElement | null>(null)
const historyList = ref<any[]>([])

async function handleSearch(resetPage = true) {
  if (resetPage) {
    searchForm.pageNum = 1
    pagination.currentPage = 1
    pagination.hasNextPage = true
  }

  loading.value = resetPage

  try {
    const response = await api.post('/api/notify-history/page', searchForm)
    if (response.data.success) {
      const pageData = response.data.data
      const newData = pageData?.records || []
      if (resetPage) {
        historyList.value = newData
      } else {
        historyList.value = [...historyList.value, ...newData]
      }
      pagination.hasNextPage = newData.length >= searchForm.pageSize
    } else {
      ElMessage.error(response.data.msg || '查询失败')
      if (!resetPage) {
        pagination.currentPage--
        searchForm.pageNum = pagination.currentPage
      }
    }
  } catch {
    /* 错误已由拦截器统一提示 */
    if (!resetPage) {
      pagination.currentPage--
      searchForm.pageNum = pagination.currentPage
    }
  } finally {
    loading.value = false
    pagination.isLoadingMore = false
    nextTick(() => {
      reinitScrollObserver()
    })
  }
}

function initScrollObserver() {
  nextTick(() => {
    if (loadMoreTrigger.value) {
      scrollObserver = new IntersectionObserver(
        (entries) => {
          entries.forEach((entry) => {
            if (
              entry.isIntersecting &&
              pagination.hasNextPage &&
              !pagination.isLoadingMore &&
              !loading.value
            ) {
              loadNextPage()
            }
          })
        },
        { rootMargin: '300px', threshold: 0.1 },
      )
      scrollObserver.observe(loadMoreTrigger.value)
    }
  })
}

function reinitScrollObserver() {
  if (scrollObserver) {
    scrollObserver.disconnect()
  }
  initScrollObserver()
}

async function loadNextPage() {
  if (!pagination.hasNextPage || pagination.isLoadingMore || loading.value) {
    return
  }
  pagination.isLoadingMore = true
  pagination.currentPage++
  searchForm.pageNum = pagination.currentPage
  await handleSearch(false)
}

async function loadNotifyConfigList() {
  try {
    const response = await api.get('/api/notify/config/list')
    if (response.data.success) {
      notifyConfigList.value = response.data.data || []
    }
  } catch {
    // 静默失败
  }
}

async function loadLocations() {
  try {
    const response = await api.get('/api/location')
    if (response.data.success) {
      locationList.value = response.data.data || []
    }
  } catch {
    // 静默失败
  }
}

function getConfigLabel(config: any) {
  const locName = locationList.value.find((l: any) => l.id === config.locationId)?.name || '未知位置'
  const typeName = getNotifyTypeName(config.type)
  return `${locName} - ${typeName} (${config.startHour}:00-${config.endHour}:00)`
}

function getLocationName(locationId: number) {
  const loc = locationList.value.find((l: any) => l.id === locationId)
  return loc ? loc.name : '未知位置'
}

function handleConfigChange() {
  handleSearch()
}

function getNotifyTypeName(notifyType: string) {
  const types: Record<string, string> = {
    STORE_ACTIVITY: '指定门店',
    MINIMUM_PAY: '最小实付',
    STORE_KEYWORD: '门店关键字',
    STACK_REBATE: '叠加套利',
  }
  return types[notifyType] || '未知'
}

function getNotifyTypeClass(notifyType: string) {
  const classes: Record<string, string> = {
    STORE_ACTIVITY: 'type-tag type-store',
    MINIMUM_PAY: 'type-tag type-pay',
    STORE_KEYWORD: 'type-tag type-keyword',
    STACK_REBATE: 'type-tag type-stack',
  }
  return classes[notifyType] || 'type-tag'
}

// 按门店聚合历史记录（同一门店的多个活动合并到一张卡片）
const groupedHistoryList = computed(() => {
  const groupMap = new Map<string, any>()
  const groups: any[] = []
  for (const item of historyList.value) {
    // 用门店名称 + 平台类型作为聚合 key
    const key = `${item.name || ''}_${item.type || ''}_${item.uniqId || item.storeId || ''}`
    let group = groupMap.get(key)
    if (!group) {
      group = {
        key,
        primary: item,
        activities: [] as any[],
        hasAvailable: false,
        createTime: item.createTime,
      }
      groupMap.set(key, group)
      groups.push(group)
    }
    group.activities.push(item)
    if (item.leftNumber > 0) {
      group.hasAvailable = true
    }
  }
  return groups
})

function formatTime(dateStr: string) {
  if (!dateStr) return ''
  const date = new Date(dateStr)
  const now = new Date()
  const isToday =
    date.getFullYear() === now.getFullYear() &&
    date.getMonth() === now.getMonth() &&
    date.getDate() === now.getDate()

  const yesterday = new Date(now)
  yesterday.setDate(yesterday.getDate() - 1)
  const isYesterday =
    date.getFullYear() === yesterday.getFullYear() &&
    date.getMonth() === yesterday.getMonth() &&
    date.getDate() === yesterday.getDate()

  const timeStr =
    date.getHours().toString().padStart(2, '0') +
    ':' +
    date.getMinutes().toString().padStart(2, '0')

  if (isToday) return '今天 ' + timeStr
  if (isYesterday) return '昨天 ' + timeStr

  const month = (date.getMonth() + 1).toString().padStart(2, '0')
  const day = date.getDate().toString().padStart(2, '0')
  return month + '-' + day + ' ' + timeStr
}

onMounted(async () => {
  await authState?.waitForAuth()
  await Promise.all([loadNotifyConfigList(), loadLocations()])
  handleSearch()
  initScrollObserver()
})

onBeforeUnmount(() => {
  if (scrollObserver) {
    scrollObserver.disconnect()
  }
})
</script>

<template>
  <div class="history-page">


    <!-- Filter bar -->
    <div class="filter-bar">
      <div class="filter-card">
        <div class="filter-icon">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="18" height="18">
            <polygon points="22 3 2 3 10 12.46 10 19 14 21 14 12.46 22 3" />
          </svg>
        </div>
        <div class="filter-body">
          <span class="filter-label">监控配置</span>
          <el-select
            v-model="searchForm.notifyConfigId"
            placeholder="全部配置"
            clearable
            @change="handleConfigChange"
            class="filter-select"
            :teleported="false"
          >
            <el-option
              v-for="config in notifyConfigList"
              :key="config.id"
              :label="getConfigLabel(config)"
              :value="config.id"
            >
              <div class="filter-option">
                <span class="option-name">{{ getLocationName(config.locationId) }}</span>
                <span :class="getNotifyTypeClass(config.type) + ' option-type'">{{ getNotifyTypeName(config.type) }}</span>
              </div>
              <div class="filter-option-sub">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="12" height="12">
                  <circle cx="12" cy="12" r="10" />
                  <polyline points="12 6 12 12 16 14" />
                </svg>
                <span>{{ config.startHour }}:00 - {{ config.endHour }}:00</span>
              </div>
            </el-option>
          </el-select>
        </div>
        <div class="filter-divider"></div>
        <div class="filter-body">
          <span class="filter-label">类型</span>
          <el-select
            v-model="searchForm.notifyType"
            placeholder="全部类型"
            clearable
            @change="handleConfigChange"
            class="filter-select"
            :teleported="false"
          >
            <el-option
              v-for="opt in notifyTypeOptions"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            >
              <div class="filter-option">
                <span :class="getNotifyTypeClass(opt.value) + ' option-type'">{{ opt.label }}</span>
              </div>
            </el-option>
          </el-select>
        </div>
      </div>
    </div>

    <!-- Content area -->
    <div class="content">
      <!-- Loading state -->
      <div v-if="loading" class="loading-container">
        <div class="loading-skeleton" v-for="n in 4" :key="n">
          <div class="skeleton-avatar"></div>
          <div class="skeleton-info">
            <div class="skeleton-line w60"></div>
            <div class="skeleton-line w40"></div>
            <div class="skeleton-line w80"></div>
          </div>
        </div>
      </div>

      <!-- Empty state -->
      <div v-else-if="historyList.length === 0" class="empty-state">
        <div class="empty-illustration">
          <svg viewBox="0 0 120 120" fill="none" width="100" height="100">
            <circle cx="60" cy="60" r="50" fill="#f0f2f5" />
            <path d="M60 30 L60 65" stroke="#d9dce1" stroke-width="4" stroke-linecap="round" />
            <circle cx="60" cy="75" r="3" fill="#d9dce1" />
            <circle cx="60" cy="60" r="35" stroke="#d9dce1" stroke-width="3" fill="none" />
          </svg>
        </div>
        <h3 class="empty-title">暂无通知记录</h3>
        <p class="empty-desc">配置监控后，通知记录将在此展示</p>
      </div>

      <!-- History list -->
      <div v-else class="history-list">
        <div
          v-for="group in groupedHistoryList"
          :key="group.key"
          class="history-card"
          :class="{ 'sold-out': !group.hasAvailable }"
        >
          <!-- Card main content -->
          <div class="card-main">
            <div class="store-avatar">
              <img v-if="group.primary.icon" :src="group.primary.icon" :alt="group.primary.name" />
              <span v-else class="avatar-letter">{{ group.primary.name?.charAt(0) || '?' }}</span>
            </div>
            <div class="store-body">
              <div class="store-name-row">
                <span class="store-name">{{ group.primary.name }}</span>
              </div>
              <div class="store-meta-row">
                <div class="store-meta-left">
                  <span class="distance-tag">{{ group.primary.distanceStr }}</span>
                  <span :class="getPlatformClass(group.primary.type)" class="badge">{{ getPlatformName(group.primary.type) }}</span>
                  <span v-if="group.primary.storeTypeEnum" class="badge store-type-badge">{{ getStoreTypeName(group.primary.storeTypeEnum) }}</span>
                </div>
                <span class="card-time">
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="12" height="12">
                    <circle cx="12" cy="12" r="10" />
                    <polyline points="12 6 12 12 16 14" />
                  </svg>
                  <span>{{ formatTime(group.createTime) }}</span>
                </span>
              </div>
            </div>
          </div>

          <!-- Activity list -->
          <div class="activity-list" :class="{ 'single-activity': group.activities.length === 1 }">
            <div
              v-for="activity in group.activities"
              :key="activity.id || activity.promotionId"
              class="activity-row"
            >
              <div class="activity-info">
                <span v-if="activity.rebateRatio" class="price-tag">
                  返<em class="rebate">{{ activity.rebateRatio }}%</em>&nbsp;最高<em>{{ activity.rebateMax }}</em>元
                </span>
                <span v-else class="price-tag">
                  满<em>{{ activity.price }}</em>返<em class="rebate">{{ activity.rebatePrice }}</em>
                </span>
                <div class="activity-tags">
                  <span :class="getNotifyTypeClass(activity.notifyType)" class="info-chip">
                    {{ getNotifyTypeName(activity.notifyType) }}
                  </span>
                  <span class="info-chip">{{ (activity.startTime && activity.endTime) ? (activity.startTime + '-' + activity.endTime) : '全天有效' }}</span>
                  <span
                    class="info-chip"
                    :class="{ 'chip-danger': activity.leftNumber <= 0, 'chip-success': activity.leftNumber > 0 }"
                  >
                    {{ activity.leftNumber > 0 ? '剩余 ' + activity.leftNumber : '已售罄' }}
                  </span>
                </div>
              </div>
            </div>
          </div>
        </div>

        <!-- Scroll load more indicator -->
        <div class="scroll-loading-container" v-if="historyList.length > 0">
          <div v-if="pagination.isLoadingMore" class="loading-more">
            <div class="loading-dots">
              <span></span><span></span><span></span>
            </div>
            <span>加载中</span>
          </div>

          <div v-else-if="!pagination.hasNextPage" class="no-more-data">
            <span class="divider-line"></span>
            <span>没有更多了</span>
            <span class="divider-line"></span>
          </div>

          <div v-else class="load-more-trigger" ref="loadMoreTrigger">
            &nbsp;
          </div>

          <div class="pagination-info">共 {{ historyList.length }} 条</div>
        </div>
      </div>
    </div>
  </div>
</template>

<style lang="scss" scoped>
// ============================================
// Variables
// ============================================
$primary: #007aff;
$primary-light: #eaf3ff;
$primary-gradient: linear-gradient(180deg, #007aff 0%, #0066e8 100%);
$success: #22c55e;
$danger: #ef4444;
$text-primary: #1a1a2e;
$text-secondary: #6b7280;
$text-hint: #9ca3af;
$bg: #f5f6fa;
$card-bg: #ffffff;
$border: #e5e7eb;
$radius-sm: 8px;
$radius-md: 12px;
$radius-lg: 16px;
$radius-xl: 20px;
$radius-full: 999px;

// ============================================
// Page header
// ============================================
.page-header {
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.68) 0%, rgba(241, 245, 249, 0.54) 100%);
  backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  -webkit-backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  border: 1px solid rgba(255, 255, 255, 0.82);
  border-radius: 22px;
  padding: 20px 24px;
  margin-bottom: 16px;
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.08),
    0 20px 42px -12px rgba(15, 23, 42, 0.18),
    inset 0 1px 0 rgba(255, 255, 255, 0.94);
  position: relative;
  overflow: hidden;
}

.header-content {
  display: flex;
  align-items: center;
  justify-content: space-between;
  position: relative;
  z-index: 1;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 16px;
}

.header-icon {
  width: 48px;
  height: 48px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.72);
  border: 1px solid rgba(255, 255, 255, 0.88);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.06),
    inset 0 1px 0 #ffffff,
    0 4px 10px -2px rgba(15, 23, 42, 0.12);
  display: flex;
  align-items: center;
  justify-content: center;
  color: $primary;
  flex-shrink: 0;
}

.header-text {
  color: rgba(15, 23, 42, 0.92);
}

.header-title {
  font-size: 20px;
  font-weight: 700;
  margin: 0 0 2px;
  line-height: 1.3;
}

.header-subtitle {
  font-size: 13px;
  color: rgba(15, 23, 42, 0.62);
  margin: 0;
  line-height: 1.4;
}

.header-stat {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 14px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.74);
  border: 1px solid rgba(255, 255, 255, 0.88);
  box-shadow: 0 0 0 1px rgba(15, 23, 42, 0.06), inset 0 1px 0 #fff;
  color: $primary;
  font-size: 13px;
  font-weight: 600;
}

// ============================================
// Filter bar
// ============================================
.filter-bar {
  margin-bottom: 16px;
}

.filter-card {
  display: flex;
  align-items: center;
  gap: 10px;
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.66) 0%, rgba(241, 245, 249, 0.52) 100%);
  backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  -webkit-backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  border-radius: 18px;
  padding: 12px 18px;
  border: 1px solid rgba(255, 255, 255, 0.80);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.07),
    0 14px 30px -10px rgba(15, 23, 42, 0.14),
    inset 0 1px 0 rgba(255, 255, 255, 0.92);
  transition: box-shadow 0.2s;
}

.filter-icon {
  width: 36px;
  height: 36px;
  border-radius: $radius-sm;
  background: $primary-light;
  color: $primary;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.filter-body {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 8px;
}

.filter-divider {
  width: 1px;
  height: 28px;
  background: $border;
  flex-shrink: 0;
}

.filter-label {
  font-size: 13px;
  font-weight: 600;
  color: $text-secondary;
  white-space: nowrap;
  flex-shrink: 0;
}

.filter-select {
  flex: 1;
  min-width: 0;

  :deep(.el-input__wrapper) {
    border-radius: $radius-sm;
    box-shadow: none !important;
    background: #f5f6fa;
    padding: 2px 10px;
    transition: background 0.2s;

    &:hover {
      background: #eef0f5;
    }

    &.is-focus {
      background: #fff;
      box-shadow: 0 0 0 2px rgba($primary, 0.15) !important;
    }
  }

  :deep(.el-input__inner) {
    font-size: 13px;
  }

  :deep(.el-select__caret) {
    color: $text-hint;
  }

  :deep(.el-input__suffix) {
    .el-icon {
      font-size: 14px;
    }
  }
}

.filter-option {
  display: flex;
  align-items: center;
  gap: 6px;
  line-height: 1.4;

  .option-name {
    font-size: 13px;
    font-weight: 600;
    color: $text-primary;
  }

  .option-type {
    font-size: 10px;
    padding: 1px 6px;
    border-radius: $radius-full;
    font-weight: 500;
    line-height: 1.6;
  }
}

.filter-option-sub {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 11px;
  color: $text-hint;
  margin-top: 2px;
  line-height: 1;

  svg {
    flex-shrink: 0;
  }
}

// ============================================
// Page layout
// ============================================
.history-page {
  padding-bottom: 20px;
  padding-bottom: calc(20px + env(safe-area-inset-bottom));
}

// ============================================
// Content area
// ============================================
.content {
  min-height: 50vh;
}

// ============================================
// Loading skeleton
// ============================================
.loading-container {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(340px, 1fr));
  gap: 14px;
}

.loading-skeleton {
  display: flex;
  gap: 12px;
  padding: 18px;
  background: $card-bg;
  border-radius: $radius-md;
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.04);
}

.skeleton-avatar {
  width: 56px;
  height: 56px;
  border-radius: $radius-sm;
  background: linear-gradient(110deg, #f0f0f0 8%, #e0e0e0 18%, #f0f0f0 33%);
  background-size: 200% 100%;
  animation: shimmer 1.5s infinite;
  flex-shrink: 0;
}

.skeleton-info {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.skeleton-line {
  height: 14px;
  border-radius: 7px;
  background: linear-gradient(110deg, #f0f0f0 8%, #e0e0e0 18%, #f0f0f0 33%);
  background-size: 200% 100%;
  animation: shimmer 1.5s infinite;

  &.w60 { width: 60%; }
  &.w40 { width: 40%; }
  &.w80 { width: 80%; }
}

@keyframes shimmer {
  0% { background-position: 200% 0; }
  100% { background-position: -200% 0; }
}

// ============================================
// Empty state
// ============================================
.empty-state {
  text-align: center;
  padding: 80px 20px;
  background: linear-gradient(165deg, rgba(255, 255, 255, 0.80) 0%, rgba(248, 250, 252, 0.66) 52%, rgba(241, 245, 249, 0.74) 100%);
  border: 1px solid rgba(255, 255, 255, 0.86);
  border-radius: 22px;
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.07),
    0 16px 32px -12px rgba(15, 23, 42, 0.14),
    inset 0 1px 0 rgba(255, 255, 255, 0.96);
}

.empty-illustration {
  margin-bottom: 20px;
}

.empty-title {
  font-size: 18px;
  font-weight: 600;
  color: $text-primary;
  margin-bottom: 8px;
}

.empty-desc {
  font-size: 14px;
  color: $text-hint;
}

// ============================================
// History list - Grid layout
// ============================================
.history-list {
  display: grid;
  grid-template-columns: 1fr;
  gap: 14px;
}

.history-card {
  background: linear-gradient(165deg, rgba(255, 255, 255, 0.80) 0%, rgba(248, 250, 252, 0.66) 52%, rgba(241, 245, 249, 0.74) 100%);
  border: 1px solid rgba(255, 255, 255, 0.86);
  border-radius: 22px;
  padding: 16px;
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.07),
    0 16px 32px -12px rgba(15, 23, 42, 0.14),
    inset 0 1px 0 rgba(255, 255, 255, 0.96);
  transition: box-shadow 0.2s, transform 0.2s;
  overflow: hidden;
  max-width: 100%;

  &.sold-out {
    .card-main {
      opacity: 0.58;
    }
    .activity-list .info-chip:not(.chip-danger) {
      opacity: 0.58;
    }
  }
}

// ============================================
// Card time
// ============================================
.card-time {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 11px;
  color: $text-hint;
  flex-shrink: 0;
}

// ============================================
// Card main
// ============================================
.card-main {
  display: flex;
  gap: 12px;
  align-items: flex-start;
}

.store-avatar {
  width: 64px;
  height: 64px;
  border-radius: $radius-sm;
  background: linear-gradient(180deg, #007aff 0%, #0066e8 100%);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  overflow: hidden;

  img {
    width: 100%;
    height: 100%;
    object-fit: cover;
  }

  .avatar-letter {
    color: #fff;
    font-size: 20px;
    font-weight: 600;
  }
}

.store-body {
  flex: 1;
  min-width: 0;
}

.store-name-row {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin-bottom: 6px;
}

.store-name {
  font-size: 15px;
  font-weight: 600;
  color: $text-primary;
  flex: 1;
  min-width: 0;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
  word-break: break-all;
  line-height: 1.35;
}

.badge {
  display: inline-flex;
  align-items: center;
  padding: 1px 6px;
  border-radius: $radius-full;
  font-size: 11px;
  font-weight: 500;
  flex-shrink: 0;
}

.store-type-badge {
  background: #e6f7eb;
  color: #248a3d;
}

.store-meta-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  font-size: 12px;
  color: $text-hint;
}

.store-meta-left {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.platform-tag {
  &.platform-meituan {
    background: #fff3cd;
    color: #856404;
  }
  &.platform-eleme {
    background: #cce5ff;
    color: #004085;
  }
  &.platform-jd {
    background: #f8d7da;
    color: #721c24;
  }
}

.price-tag {
  font-size: 13px;
  color: $text-secondary;

  em {
    font-style: normal;
    font-weight: 600;
    color: $text-primary;
  }

  .rebate {
    color: #ef4444;
    font-size: 18px;
    font-weight: 700;
  }
}

.distance-tag {
  font-size: 12px;
  color: $text-hint;
  flex-shrink: 0;
}

// ============================================
// Activity list
// ============================================
.activity-list {
  margin-top: 10px;
  border-top: 1px solid #f3f4f6;

  &.single-activity {
    .activity-row {
      padding: 10px 0 0;
    }
  }
}

.activity-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 0;
  border-bottom: 1px solid #f7f8fa;

  &:last-of-type {
    border-bottom: none;
    padding-bottom: 0;
  }
}

.activity-info {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 10px;
}

.activity-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

// ============================================
// Card tags
// ============================================
.card-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px dashed #eef0f4;
}

.info-chip {
  font-size: 12px;
  padding: 3px 8px;
  border-radius: $radius-full;
  background: #f3f4f6;
  color: $text-secondary;
  white-space: nowrap;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;

  &.chip-success {
    background: #dcfce7;
    color: #166534;
    font-weight: 500;
  }

  &.chip-danger {
    background: #fee2e2;
    color: #991b1b;
    font-weight: 500;
  }
}

.type-tag {
  &.type-store {
    background: $primary-light;
    color: $primary;
    font-weight: 500;
  }
  &.type-pay {
    background: #fef3c7;
    color: #92400e;
    font-weight: 500;
  }
  &.type-keyword {
    background: #e0f2fe;
    color: #0369a1;
    font-weight: 500;
  }
  &.type-stack {
    background: #fae8ff;
    color: #86198f;
    font-weight: 600;
  }
}

// ============================================
// Scroll loading
// ============================================
.scroll-loading-container {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  margin-top: 20px;
  padding: 16px 0;
}

.loading-more {
  display: flex;
  align-items: center;
  gap: 8px;
  color: $text-hint;
  font-size: 13px;
}

.loading-dots {
  display: flex;
  gap: 4px;

  span {
    width: 6px;
    height: 6px;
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

.no-more-data {
  display: flex;
  align-items: center;
  gap: 12px;
  color: $text-hint;
  font-size: 12px;
}

.divider-line {
  display: inline-block;
  width: 40px;
  height: 1px;
  background: $border;
}

.load-more-trigger {
  min-height: 1px;
  width: 100%;
}

.pagination-info {
  color: $text-hint;
  font-size: 12px;
}

// ============================================
// Responsive: PC larger screens
// ============================================
@media screen and (min-width: 769px) {
  .page-header {
    padding: 28px 32px;
    margin-bottom: 20px;
  }

  .header-title {
    font-size: 24px;
  }

  .header-subtitle {
    font-size: 14px;
  }

  .filter-bar {
    margin-bottom: 20px;
  }

  .filter-card {
    padding: 14px 20px;
  }

  .filter-body {
    max-width: 280px;
  }

  .history-list {
    grid-template-columns: repeat(2, 1fr);
    gap: 16px;
  }

  .loading-container {
    grid-template-columns: repeat(2, 1fr);
  }

  .history-card {
    padding: 18px;

    &:hover {
      box-shadow: 0 4px 16px rgba(0, 0, 0, 0.08);
    }
  }

  .store-avatar {
    width: 64px;
    height: 64px;
  }
}

@media screen and (min-width: 1200px) {
  .history-list {
    grid-template-columns: repeat(3, 1fr);
  }

  .loading-container {
    grid-template-columns: repeat(3, 1fr);
  }
}

// ============================================
// Responsive: mobile
// ============================================
@media screen and (max-width: 768px) {
  .page-header {
    padding: 16px 18px;
    border-radius: $radius-lg;
    margin-bottom: 12px;

    &::before,
    &::after {
      display: none;
    }
  }

  .header-icon {
    width: 40px;
    height: 40px;
  }

  .header-title {
    font-size: 18px;
  }

  .header-subtitle {
    font-size: 12px;
  }

  .header-stat {
    font-size: 12px;
    padding: 4px 10px;
  }

  .filter-card {
    padding: 10px 14px;
    }

  .filter-label {
    display: none;
  }

  .filter-divider {
    display: none;
  }

  .history-card {
    border-radius: $radius-md;
    padding: 16px;
    border: none;
    box-shadow: 0 1px 3px rgba(0, 0, 0, 0.04);

    &:hover {
      box-shadow: 0 1px 3px rgba(0, 0, 0, 0.04);
    }
  }

  .loading-container {
    grid-template-columns: 1fr;
  }

  .empty-state {
    border-radius: $radius-md;
    padding: 60px 20px;
  }


}
</style>
