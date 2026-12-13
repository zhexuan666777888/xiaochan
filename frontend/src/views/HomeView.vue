<script lang="ts">
export default {
  name: 'HomeView',
}
</script>

<script setup lang="ts">
import { ref, reactive, computed, onMounted, onActivated, onDeactivated, onBeforeUnmount, nextTick, inject } from 'vue'
import { useOfferRefresh, offerTime, silentRead } from '../composables/useOfferRefresh'
import OfferRefreshPanel from '../components/OfferRefreshPanel.vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { FormInstance } from 'element-plus'
import api from '../api'
import { getPlatformName, getPlatformClass, getStoreTypeName } from '@/constants/platform'
import { copyStoreName } from '@/composables/useClipboard'
import { getCurrentPosition } from '@/composables/useGeolocation'

const router = useRouter()

// 注入认证状态
const authState = inject<{
  isAuthenticated: { value: boolean }
  setAuthenticated: () => void
  waitForAuth: () => Promise<void>
}>('authState')!

const loading = ref(false)
const actionLoading = reactive<Record<string, boolean>>({})

// 搜索历史（最近5条不重复）
const SEARCH_HISTORY_KEY = 'xiaocan_search_history'
const searchHistory = ref<string[]>(JSON.parse(localStorage.getItem(SEARCH_HISTORY_KEY) || '[]'))
const searchInputFocused = ref(false)

function addToSearchHistory(keyword: string) {
  const trimmed = keyword.trim()
  if (!trimmed) return
  const list = searchHistory.value.filter(item => item !== trimmed)
  list.unshift(trimmed)
  searchHistory.value = list.slice(0, 5)
  localStorage.setItem(SEARCH_HISTORY_KEY, JSON.stringify(searchHistory.value))
}

function clearSearchHistory() {
  searchHistory.value = []
  localStorage.removeItem(SEARCH_HISTORY_KEY)
}

function applySearchHistory(keyword: string) {
  currentSearchName.value = keyword
  searchInputFocused.value = false
  handleSearch()
}

function onSearchInputBlur() {
  // 延迟隐藏，以便点击历史标签时能触发 mousedown
  setTimeout(() => {
    searchInputFocused.value = false
  }, 150)
}

// Tab: 'xiaochan' | 'meituan' | 'waimai' | 'xiaoxiao' | 'favorite' | 'stackRebate'
const activeTab = ref<'xiaochan' | 'meituan' | 'waimai' | 'xiaoxiao' | 'favorite' | 'stackRebate'>('xiaochan')

const searchForm = reactive({
  name: '',
  orderType: 1,
  cityCode: 321200 as number | null,
  latitude: '32.478346',
  longitude: '119.940028',
  locationId: null as number | null,
  onlyAvailable: false,
  availabilityFilter: 'ALL' as 'ALL' | 'AVAILABLE' | 'UNAVAILABLE',
  pageNum: 1,
  pageSize: 30,
})
const pagination = reactive({
  currentPage: 1,
  hasNextPage: true,
  isLoadingMore: false,
})

// 美团赏金专用状态
const meituanSearchForm = reactive({
  name: '',
  latitude: '',
  longitude: '',
  locationId: null as number | null,
  pvId: '',
})
const meituanHasNextPage = ref(true)
const meituanIsLoadingMore = ref(false)

// 歪麦专用状态
const waimaiSearchForm = reactive({
  name: '',
  latitude: '',
  longitude: '',
  locationId: null as number | null,
  scrollPageData: null as Record<string, unknown> | null,
})
const waimaiHasNextPage = ref(true)
const waimaiIsLoadingMore = ref(false)

// 晓晓优选专用状态
const xiaoxiaoSearchForm = reactive({
  name: '',
  latitude: '',
  longitude: '',
  locationId: null as number | null,
  page: 1,
  pageSize: 20,
  pagePvId: '',
  requestId: '',
})
const xiaoxiaoHasNextPage = ref(true)
const xiaoxiaoIsLoadingMore = ref(false)

// 收藏门店专用状态
const favoriteSearchForm = reactive({
  name: '',
  pageNum: 1,
  pageSize: 30,
})

interface StackActivity {
  storeTypeEnum: string
  uniqId?: string
  promotionId?: string
  observedAt?: number
  changedAt?: number
  leftNumber?: number | null
  rebateConditionStr?: string
}

interface StackPlan {
  storeName: string
  icon?: string
  distanceStr?: string
  xiaochanStore: StackActivity
  ratioStore: StackActivity
  ratioPlatformName: string
  fullPayPrice: number
  xcRebatePrice: number
  rebateRatio: number
  ratioActualRebate: number
  totalRebate: number
  netCost: number
  isFreeMeal: boolean
  historical: boolean
  bothInTime: boolean
  bothAvailable: boolean
  xcTimeRange: string
  ratioTimeRange: string
  commonTimeRange: string
}

// 叠加优惠独立筛选，避免从小蚕页带进隐藏的店名或库存限制。
const stackRebateList = ref<StackPlan[]>([])
const stackRebateLoading = ref(false)
let stackPreviewTimer: ReturnType<typeof setTimeout> | undefined
const stackKeyword = ref('')
const submittedStackKeyword = ref('')
const stackAvailability = ref<'ALL' | 'AVAILABLE' | 'UNAVAILABLE'>('ALL')
const onlyFreeMeal = ref(false)
const allStackOffers = computed(() => stackAvailability.value === 'ALL' && !onlyFreeMeal.value && !submittedStackKeyword.value)
const stackVisibleCount = ref(24)
const selectedStackPlans = ref<Record<number, number>>({})

const stackPlans = computed(() => {
  if (onlyFreeMeal.value) {
    return stackRebateList.value.filter(item => item.isFreeMeal && !item.historical)
  }
  return stackRebateList.value
})

// 服务端已按实时可抢、净付等排序。保留每档的完整条件和名额，默认展示每店第一档。
const displayedStackRebateList = computed(() => {
  const byShop = new Map<string, StackPlan[]>()
  for (const plan of stackPlans.value) {
    const name = (plan.storeName ?? '').normalize('NFKC').replace(/[\p{P}\p{Z}\s·•]/gu, '').toLowerCase()
    const plans = byShop.get(name)
    if (plans) plans.push(plan)
    else byShop.set(name, [plan])
  }
  return Array.from(byShop, ([shopKey, plans], index) => {
    const selectedPlanIndex = selectedStackPlans.value[index] ?? 0
    return { ...(plans[selectedPlanIndex] ?? plans[0]!), shopKey, plans, selectedPlanIndex }
  })
})

function selectStackPlan(shopIndex: number, planIndex: number) {
  selectedStackPlans.value[shopIndex] = planIndex
}

const visibleStackRebateList = computed(() => {
  return displayedStackRebateList.value.slice(0, stackVisibleCount.value)
})

const stackHasMore = computed(() => {
  return stackVisibleCount.value < displayedStackRebateList.value.length
})

// 搜索框双向绑定：根据 Tab 切换对应 form 的 name 字段
const currentSearchName = computed({
  get: () => {
    if (activeTab.value === 'stackRebate') return stackKeyword.value
    if (activeTab.value === 'meituan') {
      return meituanSearchForm.name
    }
    if (activeTab.value === 'waimai') {
      return waimaiSearchForm.name
    }
    if (activeTab.value === 'xiaoxiao') {
      return xiaoxiaoSearchForm.name
    }
    if (activeTab.value === 'favorite') {
      return favoriteSearchForm.name
    }
    return searchForm.name
  },
  set: (v: string) => {
    if (activeTab.value === 'stackRebate') {
      stackKeyword.value = v
    } else if (activeTab.value === 'meituan') {
      meituanSearchForm.name = v
    } else if (activeTab.value === 'waimai') {
      waimaiSearchForm.name = v
    } else if (activeTab.value === 'xiaoxiao') {
      xiaoxiaoSearchForm.name = v
    } else if (activeTab.value === 'favorite') {
      favoriteSearchForm.name = v
    } else {
      searchForm.name = v
    }
  },
})

let scrollObserver: IntersectionObserver | null = null
const loadMoreTrigger = ref<HTMLElement | null>(null)
const loadError = ref(false)
const storeList = ref<any[]>([])

// Address selection
const selectedAddress = ref<any>(null)
const selectedAddressId = ref<string | null>(null)
const addressOptions = ref<any[]>([])
const addressLoading = ref(false)
const addressPopoverVisible = ref(false)
// 「定位当前位置」按钮进行中标记（防止重复点击、按钮显示"定位中..."）
const locating = ref(false)
const addressSearchKeyword = ref('')
let addressSearchTimer: ReturnType<typeof setTimeout> | null = null

// Notify config dialog
const notifyConfigVisible = ref(false)
const notifyConfigSaving = ref(false)
const notifyConfigFormRef = ref<FormInstance>()
const notifyConfigForm = reactive({
  startHour: 8,
  endHour: 22,
  intervalMinutes: 5,
  weeks: ['1', '2', '3', '4', '5', '6', '7'] as string[],
  cron: '',
  remindFrequency: 'ONCE',
})
const notifyConfigCronCollapseActive = ref<string[]>([])
const notifyConfigRules = {
  startHour: [
    {
      validator: (_rule: any, value: number, callback: any) => {
        if (!notifyConfigForm.cron && (value === null || value === undefined)) {
          callback(new Error('未填写 cron 时，开始时间必填'))
        } else {
          callback()
        }
      },
      trigger: 'blur',
    },
  ],
  endHour: [
    {
      validator: (_rule: any, value: number, callback: any) => {
        if (!notifyConfigForm.cron && (value === null || value === undefined)) {
          callback(new Error('未填写 cron 时，结束时间必填'))
        } else {
          callback()
        }
      },
      trigger: 'blur',
    },
  ],
  weeks: [
    {
      validator: (_rule: any, value: string[], callback: any) => {
        if (!notifyConfigForm.cron && (!value || value.length === 0)) {
          callback(new Error('未填写 cron 时，请至少选择一天'))
        } else {
          callback()
        }
      },
      trigger: 'change',
    },
  ],
  cron: [
    {
      validator: (_rule: any, value: string, callback: any) => {
        const trimmed = value ? value.trim() : ''
        if (!trimmed) {
          if (notifyConfigForm.startHour == null || notifyConfigForm.endHour == null || !notifyConfigForm.weeks || notifyConfigForm.weeks.length === 0) {
            callback(new Error('未填写 cron 时，开始时间、结束时间、运行星期必须填写'))
          } else {
            callback()
          }
        } else {
          const parts = trimmed.split(/\s+/)
          if (parts.length !== 6) {
            callback(new Error('cron 表达式应为 6 位，以空格分隔（含秒），如：0 15 9 * * ?'))
          } else {
            callback()
          }
        }
      },
      trigger: 'blur',
    },
  ],
}
const weekOptions = [
  { label: '周一', value: '1' },
  { label: '周二', value: '2' },
  { label: '周三', value: '3' },
  { label: '周四', value: '4' },
  { label: '周五', value: '5' },
  { label: '周六', value: '6' },
  { label: '周日', value: '7' },
]
const currentNotifyStore = ref<any>(null)

// 其它搜索 dialog
const otherSearchVisible = ref(false)
const otherSearchKeyword = ref('')
const otherSearchResults = ref<any[]>([])
const otherSearchLoading = ref(false)
const otherSearchDone = ref(false)
const currentOtherSearchActivity = ref<any>(null)
const defaultCityCode = 321200

const loadedPages = computed(() => {
  return Math.ceil(storeList.value.length / searchForm.pageSize)
})

// 当前 Tab 的加载状态聚合
const currentTabIsLoadingMore = computed(() => {
  if (activeTab.value === 'meituan') return meituanIsLoadingMore.value
  if (activeTab.value === 'waimai') return waimaiIsLoadingMore.value
  if (activeTab.value === 'xiaoxiao') return xiaoxiaoIsLoadingMore.value
  return pagination.isLoadingMore
})

const currentTabHasNextPage = computed(() => {
  if (activeTab.value === 'meituan') return meituanHasNextPage.value
  if (activeTab.value === 'waimai') return waimaiHasNextPage.value
  if (activeTab.value === 'xiaoxiao') return xiaoxiaoHasNextPage.value
  return pagination.hasNextPage
})

// 按 type + uniqId 聚合门店列表
const groupedStoreList = computed(() => {
  const groupMap = new Map<string, any>()
  const groups: any[] = []
  for (const store of storeList.value) {
    const key = `${store.type || ''}_${store.uniqId || String(store.promotionId || store.storeId || Math.random())}`
    let group = groupMap.get(key)
    if (!group) {
      group = {
        uniqId: key,
        primary: store,
        activities: [] as any[],
        hasAvailable: false,
      }
      groupMap.set(key, group)
      groups.push(group)
    }
    group.activities.push(store)
    if (!store.historical && store.leftNumber > 0) {
      group.hasAvailable = true
    }
  }
  return groups
})

// 其它搜索结果按 type+storeTypeEnum+uniqId 聚合，复用首页门店卡片
const otherSearchGroupedList = computed(() => {
  const groupMap = new Map<string, any>()
  const groups: any[] = []
  for (const store of otherSearchResults.value) {
    const key = `${store.type || ''}_${store.storeTypeEnum || ''}_${store.uniqId || String(store.promotionId || store.storeId || Math.random())}`
    let group = groupMap.get(key)
    if (!group) {
      group = {
        uniqId: key,
        primary: store,
        activities: [] as any[],
        hasAvailable: false,
      }
      groupMap.set(key, group)
      groups.push(group)
    }
    group.activities.push(store)
    if (!store.historical && store.leftNumber > 0) {
      group.hasAvailable = true
    }
  }
  return groups
})

const xiaochanSource = ref('')
const submittedXcName = ref('')
const refresh = useOfferRefresh()
const { status: refreshStatus, saving: refreshSaving, offline: refreshOffline, changeMode: changeRefreshMode } = refresh

// 各渠道共用列表；切换地址、筛选或页签后，旧请求不能再写入新视图。
const homeSessionToken = localStorage.getItem('token')
let disposed = false
let listRequestVersion = 0

function isCurrentSession() {
  return !disposed && homeSessionToken === localStorage.getItem('token')
}

function invalidateListRequests() {
  refresh.reset()
  listRequestVersion++
  clearTimeout(stackPreviewTimer)
  loading.value = false
  stackRebateLoading.value = false
  pagination.isLoadingMore = false
  meituanIsLoadingMore.value = false
  waimaiIsLoadingMore.value = false
  xiaoxiaoIsLoadingMore.value = false
}

function beginListRequest(resetPage = true) {
  if (resetPage) invalidateListRequests()
  const version = ++listRequestVersion
  return () => isCurrentSession() && version === listRequestVersion
}

const xiaochanSourceTip = computed(() => {
  switch (xiaochanSource.value) {
    case 'partial':
    case 'fallback':
      return '只查到部分活动，未确认的名额不参与可抢筛选。'
    case 'snapshot':
    case 'stale':
      return '当前展示上次记录，名额尚未重新确认。'
    case 'none':
      return '暂时无法确认这个地址的活动。'
    default:
      return ''
  }
})

const xcEmptyTitle = computed(() => {
  if (xiaochanSourceTip.value) return '暂无已确认的活动'
  if (submittedXcName.value) return '没找到「' + submittedXcName.value + '」的匹配活动'
  if (searchForm.availabilityFilter === 'AVAILABLE') return '附近暂时没有可抢活动'
  if (searchForm.availabilityFilter === 'UNAVAILABLE') return '没有符合当前筛选的活动'
  return '附近暂时没有满减活动'
})

function followNearby(capability: unknown, query: typeof searchForm, current: () => boolean) {
  if (!query.locationId || selectedAddress.value?._isSearchResult) return
  refresh.follow(capability, {
    locationId: query.locationId,
    current,
    markStale() {
      storeList.value = storeList.value.map(s => ({ ...s, historical: true }))
      xiaochanSource.value = 'stale'
    },
    async pull(valid) {
      const pages = Math.min(10, Math.max(1, pagination.currentPage))
      const result = await api.post('/api/xiaochan/query', {
        ...query, pageNum: 1, localOnly: true, visiblePages: pages,
      }, silentRead)
      if (!valid()) return
      if (!result.data.success || !Array.isArray(result.data.data)) throw new Error('列表更新未完成')
      const source = String(result.headers?.['x-xc-source'] || 'none')
      if (source === 'none' && !result.data.data.length && storeList.value.length) {
        storeList.value = storeList.value.map(s => ({ ...s, historical: true }))
        xiaochanSource.value = 'stale'
        return
      }
      storeList.value = result.data.data
      xiaochanSource.value = source
      pagination.currentPage = Math.max(1, Math.ceil(storeList.value.length / query.pageSize))
      searchForm.pageNum = pagination.currentPage
      pagination.hasNextPage = !query.name && storeList.value.length >= pages * query.pageSize && pages < 10
    },
  })
}

async function fetchXiaochanList(resetPage = true) {
  const isCurrentRequest = beginListRequest(resetPage)
  if (resetPage) {
    searchForm.pageNum = 1
    pagination.currentPage = 1
    pagination.hasNextPage = true
  }

  loading.value = resetPage

  try {
    const query = { ...searchForm }
    const response = await api.post('/api/xiaochan/query', query)
    if (!isCurrentRequest()) return
    if (response.data.success) {
      loadError.value = false
      const newData = response.data.data || []
      if (resetPage) {
        storeList.value = newData
      } else {
        storeList.value = [...storeList.value, ...newData]
      }
      pagination.hasNextPage = newData.length >= searchForm.pageSize
      submittedXcName.value = query.name.trim()
      followNearby(response.headers?.['x-xc-refresh'], query, isCurrentRequest)
      xiaochanSource.value = String(response.headers?.['x-xc-source'] || 'unknown')
    } else {
      ElMessage.error(response.data.msg || '查询失败')
      loadError.value = true
      if (!resetPage) {
        pagination.currentPage--
        searchForm.pageNum = pagination.currentPage
      }
    }
  } catch {
    if (!isCurrentRequest()) return
    /* 错误已由拦截器统一提示 */
    loadError.value = true
    if (!resetPage) {
      pagination.currentPage--
      searchForm.pageNum = pagination.currentPage
    }
  } finally {
    if (isCurrentRequest()) {
      loading.value = false
      pagination.isLoadingMore = false
      nextTick(() => {
        reinitScrollObserver()
      })
    }
  }
}

async function fetchMeituanList(resetPage = true) {
  const isCurrentRequest = beginListRequest(resetPage)
  if (resetPage) {
    meituanSearchForm.pvId = ''
    meituanHasNextPage.value = true
    storeList.value = []
  }

  // 同步地址坐标
  meituanSearchForm.latitude = searchForm.latitude
  meituanSearchForm.longitude = searchForm.longitude
  meituanSearchForm.locationId = searchForm.locationId

  loading.value = resetPage

  try {
    const response = await api.post('/api/xiaochan/mtsj', { ...meituanSearchForm })
    if (!isCurrentRequest()) return
    if (response.data.success) {
      loadError.value = false
      const data = response.data.data
      xiaochanSource.value = String(response.headers?.['x-xc-source'] || 'unknown')
      const newItems: any[] = data.storeInfos || []
      const isSearchMode = !!(meituanSearchForm.name && meituanSearchForm.name.trim())

      if (resetPage) {
        storeList.value = newItems
      } else {
        // 去重追加，防止重复追加相同的门店/活动
        const existingKeys = new Set(
          storeList.value.map(
            (s: any) => `${s.uniqId || ''}_${s.promotionId || ''}_${s.name || ''}`
          )
        )
        const uniqueNewItems = newItems.filter(
          (s: any) => !existingKeys.has(`${s.uniqId || ''}_${s.promotionId || ''}_${s.name || ''}`)
        )
        if (uniqueNewItems.length > 0) {
          storeList.value = [...storeList.value, ...uniqueNewItems]
        } else {
          // 全部为重复数据，说明已无更多
          meituanHasNextPage.value = false
        }
      }

      if (isSearchMode) {
        // 搜索模式下，上游搜索接口一次性返回全部匹配结果，不支持游标分页，直接置为无下一页，防止重复刷屏
        meituanHasNextPage.value = false
      } else {
        // 普通浏览模式：判据与后端 MtsjRatioAdapter 保持一致——「本页是否带来新活动」，
        // 而不是「游标是否变化」。上游的 pv_id 是服务端会话级令牌，响应里往往原样回显
        // （== 传入值），按游标回显判终止会把这个页签的覆盖截断在头一两页。
        // 追加阶段已按 uniqId+promotionId+name 去重：有新数据 → 还有下一页；全重复 → 到头了。
        if (newItems.length === 0) {
          meituanHasNextPage.value = false
        } else if (resetPage) {
          meituanHasNextPage.value = true
        }
        if (data.pagePvId) {
          meituanSearchForm.pvId = data.pagePvId
        }
      }
    } else {
      ElMessage.error(response.data.msg || '查询失败')
      loadError.value = true
    }
  } catch {
    if (!isCurrentRequest()) return
    /* 错误已由拦截器统一提示 */
    loadError.value = true
  } finally {
    if (isCurrentRequest()) {
      loading.value = false
      meituanIsLoadingMore.value = false
      nextTick(() => {
        reinitScrollObserver()
      })
    }
  }
}

async function fetchWaimaiList(resetPage = true) {
  const isCurrentRequest = beginListRequest(resetPage)
  if (resetPage) {
    // 重新查询时重置分页游标
    waimaiSearchForm.scrollPageData = null
    waimaiHasNextPage.value = true
    storeList.value = []
  }

  // 同步地址坐标
  waimaiSearchForm.latitude = searchForm.latitude
  waimaiSearchForm.longitude = searchForm.longitude
  waimaiSearchForm.locationId = searchForm.locationId

  loading.value = resetPage

  try {
    const response = await api.post('/api/wmmt/shopList', { ...waimaiSearchForm })
    if (!isCurrentRequest()) return
    if (response.data.success) {
      loadError.value = false
      const data = response.data.data
      const newItems: any[] = data.storeInfos || []
      if (resetPage) {
        storeList.value = newItems
      } else {
        storeList.value = [...storeList.value, ...newItems]
      }
      // 本地覆盖后端返回的完整 scrollPageData，不做任何修改
      waimaiSearchForm.scrollPageData = data.scrollPageData || null
      // 返回的 scrollPageData 为 null 或 storeInfos 为空时视为无下一页
      waimaiHasNextPage.value = data.scrollPageData != null && newItems.length > 0
    } else {
      ElMessage.error(response.data.msg || '查询失败')
      loadError.value = !resetPage
    }
  } catch {
    if (!isCurrentRequest()) return
    /* 错误已由拦截器统一提示 */
    loadError.value = !resetPage
  } finally {
    if (isCurrentRequest()) {
      loading.value = false
      waimaiIsLoadingMore.value = false
      nextTick(() => {
        reinitScrollObserver()
      })
    }
  }
}

async function fetchXiaoxiaoList(resetPage = true) {
  const isCurrentRequest = beginListRequest(resetPage)
  if (resetPage) {
    xiaoxiaoSearchForm.page = 1
    xiaoxiaoSearchForm.pagePvId = ''
    xiaoxiaoSearchForm.requestId = ''
    xiaoxiaoHasNextPage.value = true
    storeList.value = []
  }

  // 同步地址坐标
  xiaoxiaoSearchForm.latitude = searchForm.latitude
  xiaoxiaoSearchForm.longitude = searchForm.longitude
  xiaoxiaoSearchForm.locationId = searchForm.locationId

  loading.value = resetPage

  try {
    const response = await api.post('/api/xiaoxiao/taskList', { ...xiaoxiaoSearchForm })
    if (!isCurrentRequest()) return
    if (response.data.success) {
      loadError.value = false
      const data = response.data.data || {}
      const newItems: any[] = data.storeInfos || []

      if (resetPage) {
        storeList.value = newItems
      } else {
        // 去重追加，防止重复追加相同的门店/活动
        const existingKeys = new Set(
          storeList.value.map(
            (s: any) => `${s.uniqId || ''}_${s.promotionId || ''}_${s.name || ''}`
          )
        )
        const uniqueNewItems = newItems.filter(
          (s: any) => !existingKeys.has(`${s.uniqId || ''}_${s.promotionId || ''}_${s.name || ''}`)
        )
        if (uniqueNewItems.length > 0) {
          storeList.value = [...storeList.value, ...uniqueNewItems]
        } else {
          xiaoxiaoHasNextPage.value = false
        }
      }

      if (data.pagePvId) {
        xiaoxiaoSearchForm.pagePvId = data.pagePvId
      }
      if (data.requestId) {
        xiaoxiaoSearchForm.requestId = data.requestId
      }

      if (newItems.length === 0) {
        xiaoxiaoHasNextPage.value = false
      }
    } else {
      ElMessage.error(response.data.msg || '查询失败')
      loadError.value = !resetPage
      if (!resetPage) {
        xiaoxiaoSearchForm.page--
      }
    }
  } catch {
    if (!isCurrentRequest()) return
    /* 错误已由拦截器统一提示 */
    loadError.value = !resetPage
    if (!resetPage) {
      xiaoxiaoSearchForm.page--
    }
  } finally {
    if (isCurrentRequest()) {
      loading.value = false
      xiaoxiaoIsLoadingMore.value = false
      nextTick(() => {
        reinitScrollObserver()
      })
    }
  }
}

async function fetchFavoriteList(resetPage = true) {
  const isCurrentRequest = beginListRequest(resetPage)
  if (!selectedAddress.value || !selectedAddress.value.id) {
    ElMessage.warning('请先选择地址')
    return
  }

  if (resetPage) {
    favoriteSearchForm.pageNum = 1
    pagination.currentPage = 1
    pagination.hasNextPage = true
  }

  loading.value = resetPage

  try {
    const response = await api.post('/api/favorite/stores', {
      locationId: selectedAddress.value.id,
      storeType: undefined,
      storeName: favoriteSearchForm.name,
      pageNum: favoriteSearchForm.pageNum,
      pageSize: favoriteSearchForm.pageSize,
    })
    if (!isCurrentRequest()) return
    if (response.data.success) {
      loadError.value = false
      const pageData = response.data.data || {}
      const newItems: any[] = pageData.records || []
      if (resetPage) {
        storeList.value = newItems
      } else {
        storeList.value = [...storeList.value, ...newItems]
      }
      const total = pageData.total || 0
      pagination.hasNextPage = newItems.length >= favoriteSearchForm.pageSize && storeList.value.length < total
    } else {
      ElMessage.error(response.data.msg || '查询失败')
      loadError.value = !resetPage
      if (!resetPage) {
        pagination.currentPage--
        favoriteSearchForm.pageNum = pagination.currentPage
      }
    }
  } catch {
    if (!isCurrentRequest()) return
    /* 错误已由拦截器统一提示 */
    loadError.value = !resetPage
    if (!resetPage) {
      pagination.currentPage--
      favoriteSearchForm.pageNum = pagination.currentPage
    }
  } finally {
    if (isCurrentRequest()) {
      loading.value = false
      pagination.isLoadingMore = false
      nextTick(() => {
        reinitScrollObserver()
      })
    }
  }
}

function getDefaultStoreType(): string {
  if (activeTab.value === 'meituan') return 'XC_MTSJ'
  if (activeTab.value === 'waimai') return 'WM_MANJIAN'
  if (activeTab.value === 'xiaoxiao') return 'XX_MTSJ'
  return 'XC_MANJIAN'
}

function isFavorite(store: any) {
  return !!store.favoriteId
}

// 防抖：快速双击关注按钮会重复发 POST/DELETE（旧实现无任何锁定）
const favoriteToggling = new Set<string>()

async function handleFavoriteToggle(store: any) {
  const key = String(store.uniqId ?? store.name ?? '')
  if (favoriteToggling.has(key)) return
  if (!selectedAddress.value || !selectedAddress.value.id) {
    ElMessage.warning('请先选择地址')
    return
  }

  favoriteToggling.add(key)
  try {
    if (store.favoriteId) {
      await handleRemoveFavorite(store)
    } else {
      const storeType = store.storeTypeEnum || getDefaultStoreType()
      await handleSaveFavorite(store, storeType)
    }
  } finally {
    favoriteToggling.delete(key)
  }
}

async function handleRemoveFavorite(store: any) {
  if (!store.favoriteId) return
  try {
    const response = await api.delete(`/api/favorite/${store.favoriteId}`)
    if (response.data.success) {
      ElMessage.success('已取消收藏')
      store.favoriteId = null
      if (activeTab.value === 'favorite') {
        await fetchFavoriteList()
      }
    } else {
      ElMessage.error(response.data.msg || '取消收藏失败')
    }
  } catch {
    /* 错误已由拦截器统一提示 */
  }
}

async function handleSaveFavorite(store: any, storeType: string) {
  try {
    const response = await api.post('/api/favorite/save', {
      locationId: selectedAddress.value?.id,
      uniqueId: store.uniqId,
      storeType,
      icon: store.icon,
      name: store.name,
      type: store.type,
      distance: store.distanceStr,
    })
    if (response.data.success) {
      ElMessage.success('收藏成功')
      store.favoriteId = response.data.data
    } else {
      ElMessage.error(response.data.msg || '收藏失败')
    }
  } catch {
    /* 错误已由拦截器统一提示 */
  }
}

/**
 * 格式化返现比例为标准百分比（例如 24% 或 56%）
 * 自动适配入参是百分比整数（24）还是小数比例（0.24）
 */
function formatRatioPercent(val: number | string | null | undefined): string {
  if (val == null) return '0'
  const num = Number(val)
  if (isNaN(num)) return '0'
  const percent = num > 1 ? num : num * 100
  return Number(percent.toFixed(1)).toString()
}

function getAvailabilityFilterLabel(val: 'ALL' | 'AVAILABLE' | 'UNAVAILABLE'): string {
  if (val === 'AVAILABLE') return '可抢'
  if (val === 'UNAVAILABLE') return '不可抢'
  return '全部'
}

function handleAvailabilitySelect(cmd: string | number | object) {
  const val = cmd as 'ALL' | 'AVAILABLE' | 'UNAVAILABLE'
  searchForm.availabilityFilter = val
  searchForm.onlyAvailable = (val === 'AVAILABLE')
  handleSearch()
}

function resetStackFilters() {
  stackKeyword.value = ''
  stackAvailability.value = 'ALL'
  onlyFreeMeal.value = false
}

function setAvailabilityFilter(val: 'ALL' | 'AVAILABLE' | 'UNAVAILABLE') {
  if (val === 'ALL') resetStackFilters()
  else stackAvailability.value = val
  return handleSearch()
}

function toggleOnlyFreeMeal() {
  onlyFreeMeal.value = !onlyFreeMeal.value
  return handleSearch()
}

function resetStackResults() {
  stackRebateList.value = []
  stackVisibleCount.value = 24
  poolStatus.value = null
  expandedRatioCompare.value = {}
  selectedStackPlans.value = {}
  submittedStackKeyword.value = ''
}

// 预览只读已经到达的分页。最终结果、切换地址或换号都能让迟到的预览失效。
async function previewStackResults(query: Record<string, unknown>, isCurrent: () => boolean) {
  if (!isCurrent() || !stackRebateLoading.value) return
  try {
    const response = await api.post('/api/compare/stack-rebate', { ...query, previewOnly: true })
    if (!isCurrent() || !stackRebateLoading.value) return
    if (response.data.success && Array.isArray(response.data.data)) {
      stackRebateList.value = response.data.data
    }
  } catch {
    // 完整查询仍在运行，预览失败不能清空它或将页面标为失败。
  }
}

function planKey(item: StackPlan) {
  return JSON.stringify([item.ratioPlatformName, item.xiaochanStore?.uniqId, item.xiaochanStore?.promotionId,
    item.fullPayPrice, item.xcTimeRange, item.ratioStore?.promotionId, item.rebateRatio, item.ratioTimeRange])
}

// 排序会随库存和价格改变，按分店和档位保留用户展开的方案。
function updateStackPlans(rows: StackPlan[]) {
  const chosen = new Map<string, string>()
  const opened = new Set<string>()
  displayedStackRebateList.value.forEach((item, i) => {
    if (selectedStackPlans.value[i] != null) chosen.set(item.shopKey, planKey(item))
    if (expandedRatioCompare.value[i]) opened.add(item.shopKey)
  })
  selectedStackPlans.value = {}
  expandedRatioCompare.value = {}
  stackRebateList.value = rows
  displayedStackRebateList.value.forEach((item, i) => {
    const key = chosen.get(item.shopKey)
    const index = key == null ? -1 : item.plans.findIndex(plan => planKey(plan) === key)
    if (index >= 0) selectedStackPlans.value[i] = index
    if (opened.has(item.shopKey)) expandedRatioCompare.value[i] = true
  })
}

async function fetchStackRebateList() {
  const isCurrentRequest = beginListRequest()
  stackRebateLoading.value = true
  loadError.value = false
  resetStackResults()
  submittedStackKeyword.value = stackKeyword.value.trim()
  try {
    const rawLocId = (!selectedAddress.value?._isSearchResult && selectedAddress.value?.id)
      ? Number(selectedAddress.value.id)
      : null
    const safeLocationId = (rawLocId && Number.isSafeInteger(rawLocId) && rawLocId > 0 && rawLocId < 2147483647)
      ? rawLocId
      : null

    const scope = {
      locationId: safeLocationId,
      longitude: searchForm.longitude,
      latitude: searchForm.latitude,
      cityCode: searchForm.cityCode,
      keyword: submittedStackKeyword.value,
    }
    const query = {
      ...scope,
      onlyOverlap: true,
      includeAllPlans: true,
      onlyFreeMeal: onlyFreeMeal.value,
      onlyAvailable: stackAvailability.value === 'AVAILABLE',
      availabilityFilter: stackAvailability.value,
    }
    stackPreviewTimer = setTimeout(async () => {
      await previewStackResults(query, isCurrentRequest)
      // 先到的分页没有配对时，在等待后续页期间再读一次缓存。已有结果就留在屏幕上。
      if (isCurrentRequest() && stackRebateLoading.value && !stackRebateList.value.length) {
        stackPreviewTimer = setTimeout(() => previewStackResults(query, isCurrentRequest), 5800)
      }
    }, 4200)
    const response = await api.post('/api/compare/stack-rebate', query, {
      // 叠加分析要实时拉取多个平台（比例返池需翻多页），耗时明显高于普通接口，
      // 单独放宽超时，避免被全局的 30s 掐断后误报"网络错误"。
      timeout: 60000,
    })
    if (!isCurrentRequest()) return
    if (response.data.success && Array.isArray(response.data.data)) {
      expandedRatioCompare.value = {}
      selectedStackPlans.value = {}
      stackRebateList.value = response.data.data
      void loadPoolStatus(isCurrentRequest, scope)
      if (safeLocationId) refresh.follow(response.headers?.['x-xc-refresh'], {
        locationId: safeLocationId,
        current: isCurrentRequest,
        markStale() {
          updateStackPlans(stackRebateList.value.map(p => ({ ...p, historical: true, bothAvailable: false })))
        },
        async pull(valid) {
          const result = await api.post('/api/compare/stack-rebate', { ...query, localOnly: true }, silentRead)
          if (!valid()) return
          if (!result.data.success || !Array.isArray(result.data.data)) throw new Error('叠加更新未完成')
          updateStackPlans(result.data.data)
          await loadPoolStatus(valid, scope)
        },
      })
    } else {
      loadError.value = true
      ElMessage.error(response.data.msg || '叠加优惠加载失败')
    }
  } catch {
    if (isCurrentRequest()) loadError.value = true
  } finally {
    if (isCurrentRequest()) {
      clearTimeout(stackPreviewTimer)
      if (loadError.value) resetStackResults()
      stackRebateLoading.value = false
      nextTick(() => {
        reinitScrollObserver()
      })
    }
  }
}

// 渠道健康条：本次叠加结果由哪些渠道贡献了多少条。
// 后端缓存未热（本次还没拉过池）时返回 null，此时隐藏该行而不是显示 0，
// 避免把"还没拉过"误读成"渠道挂了"。
const poolStatus = ref<any>(null)

const stackChannelWarnings = computed(() => {
  const issues = poolStatus.value?.channelIssues ?? {}
  const labels: Record<string, string> = {
    partial: '仅返回部分活动', timeout: '查询超时', unavailable: '暂不可用',
    login: '需要重新登录', disabled: '未启用', unbound: '未绑定',
    stale: '仅有过期数据', snapshot: '仅有历史记录', fallback: '仅返回部分活动',
  }
  const warnings = Object.entries(issues).map(([name, issue]) => name + (labels[String(issue)] ?? '暂不可用'))
  if (poolStatus.value?.xcListUnavailable && !issues['小蚕满减']) warnings.push('小蚕满减列表暂不可用')
  return warnings
})

const stackEmptyTitle = computed(() => {
  const status = poolStatus.value
  const keyword = submittedStackKeyword.value
  const filter = stackAvailability.value
  if (stackChannelWarnings.value.length && (!status?.localFullCount || !status?.localRatioCount)) {
    return '部分平台未查全，暂时无法确认叠加优惠'
  }
  const prefix = keyword ? '「' + keyword + '」' : '当前'
  const mode = filter === 'AVAILABLE' ? '可抢的' : filter === 'UNAVAILABLE' ? '暂不可抢的' : ''
  if (onlyFreeMeal.value) return prefix + '没查到' + mode + ' 0 元单'
  if (keyword || mode) return prefix + '没查到' + mode + '叠加优惠'
  if (status?.localFullCount === 0) return '附近没查到符合条件的满减活动'
  if (status?.localRatioCount === 0) return '附近没查到符合条件的比例返活动'
  return '暂时没找到同一家店的满减和比例返'
})

const stackEmptyDetail = computed(() => {
  const status = poolStatus.value
  if (status?.pairedShopCount == null || stackChannelWarnings.value.length) return ''
  if (status.pairedShopCount > 0) {
    if (onlyFreeMeal.value) return '取消“仅 0 元免单”可以查看其他价位。'
    if (stackAvailability.value === 'AVAILABLE') return '有同店活动，但名额或抢单时段暂不满足条件。'
    return ''
  }
  if (!submittedStackKeyword.value) return ''
  const full = status.matchedFullShopCount
  const ratio = status.matchedRatioShopCount
  if (full && ratio) return '满减和比例返都有结果，但未能确认是同一家分店。'
  if (full) return '只查到满减，附近没有匹配的比例返。'
  if (ratio) return '只查到比例返，附近没有匹配的满减。'
  return ''
})

function stackStockLabel(item: StackPlan): string {
  if (item.historical) return '历史记录'
  if (!item.bothInTime) return '不在共同抢单时段'
  if (item.xiaochanStore?.leftNumber != null && item.xiaochanStore.leftNumber <= 0) return '满减名额已满'
  if (item.ratioStore?.leftNumber != null && item.ratioStore.leftNumber <= 0) return '比例返名额已满'
  if (!item.bothAvailable) return '名额未确认'
  return '可抢'
}

function stackQuotaText(left: number | null | undefined, historical: boolean) {
  if (historical) return '历史记录'
  if (left == null) return '名额未确认'
  return left > 0 ? '余 ' + left + ' 份' : '名额已满'
}

async function loadPoolStatus(isCurrentRequest: () => boolean, scope: Record<string, unknown>) {
  try {
    const response = await api.get('/api/compare/pool-status', scope, silentRead)
    if (!isCurrentRequest()) return
    if (response.data.success) {
      poolStatus.value = response.data.data
    }
  } catch {
    // 健康条是辅助信息，拉不到就静默隐藏
    if (isCurrentRequest()) poolStatus.value = null
  }
}

async function handleSearch(resetPage = true) {
  if (!isCurrentSession()) return
  if (resetPage) {
    loadError.value = false
    addToSearchHistory(currentSearchName.value)
  }
  if (activeTab.value === 'stackRebate') {
    await fetchStackRebateList()
    return
  }
  if (activeTab.value === 'favorite') {
    await fetchFavoriteList()
    return
  }
  if (activeTab.value === 'meituan') {
    await fetchMeituanList(resetPage)
  } else if (activeTab.value === 'waimai') {
    await fetchWaimaiList(resetPage)
  } else if (activeTab.value === 'xiaoxiao') {
    await fetchXiaoxiaoList(resetPage)
  } else {
    await fetchXiaochanList(resetPage)
  }
}

async function handleTabChange(tab: 'xiaochan' | 'meituan' | 'waimai' | 'xiaoxiao' | 'favorite' | 'stackRebate') {
  activeTab.value = tab
  if (tab === 'stackRebate') resetStackFilters()
  loadError.value = false
  storeList.value = []
  pagination.hasNextPage = true
  meituanHasNextPage.value = true
  waimaiHasNextPage.value = true
  xiaoxiaoHasNextPage.value = true
  if (tab === 'favorite' || tab === 'stackRebate') {
    meituanHasNextPage.value = false
    waimaiHasNextPage.value = false
    xiaoxiaoHasNextPage.value = false
    favoriteSearchForm.pageNum = 1
    pagination.currentPage = 1
  }
  await handleSearch(true)
}

function openXiaoxiaoConfig() {
  window.dispatchEvent(new CustomEvent('open-token-dialog', { detail: { tab: 'xiaoxiao' } }))
}

function handleSort(orderType: number) {
  searchForm.orderType = orderType
  handleSearch()
}

function initScrollObserver() {
  nextTick(() => {
    if (isCurrentSession() && loadMoreTrigger.value) {
      scrollObserver = new IntersectionObserver(
        (entries) => {
          const entry = entries[0]
          if (activeTab.value === 'stackRebate') {
            if (entry?.isIntersecting && stackHasMore.value && !stackRebateLoading.value) {
              stackVisibleCount.value += 24
              nextTick(() => reinitScrollObserver())
            }
            return
          }
          let hasNext = false
          let isLoadingMore = false
          if (activeTab.value === 'meituan') {
            hasNext = meituanHasNextPage.value
            isLoadingMore = meituanIsLoadingMore.value
          } else if (activeTab.value === 'waimai') {
            hasNext = waimaiHasNextPage.value
            isLoadingMore = waimaiIsLoadingMore.value
          } else if (activeTab.value === 'xiaoxiao') {
            hasNext = xiaoxiaoHasNextPage.value
            isLoadingMore = xiaoxiaoIsLoadingMore.value
          } else if (activeTab.value === 'favorite') {
            hasNext = pagination.hasNextPage
            isLoadingMore = pagination.isLoadingMore
          } else {
            hasNext = pagination.hasNextPage
            isLoadingMore = pagination.isLoadingMore
          }
          if (
            entry?.isIntersecting &&
            hasNext &&
            !isLoadingMore &&
            !loading.value &&
            !loadError.value
          ) {
            loadNextPage()
          }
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
  if (!isCurrentSession() || loadError.value) return
  if (activeTab.value === 'meituan') {
    if (!meituanHasNextPage.value || meituanIsLoadingMore.value || loading.value) return
    meituanIsLoadingMore.value = true
    await fetchMeituanList(false)
  } else if (activeTab.value === 'waimai') {
    if (!waimaiHasNextPage.value || waimaiIsLoadingMore.value || loading.value) return
    waimaiIsLoadingMore.value = true
    await fetchWaimaiList(false)
  } else if (activeTab.value === 'xiaoxiao') {
    if (!xiaoxiaoHasNextPage.value || xiaoxiaoIsLoadingMore.value || loading.value) return
    xiaoxiaoIsLoadingMore.value = true
    xiaoxiaoSearchForm.page++
    await fetchXiaoxiaoList(false)
  } else if (activeTab.value === 'favorite') {
    if (!pagination.hasNextPage || pagination.isLoadingMore || loading.value) return
    pagination.isLoadingMore = true
    pagination.currentPage++
    favoriteSearchForm.pageNum = pagination.currentPage
    await fetchFavoriteList(false)
  } else {
    if (!pagination.hasNextPage || pagination.isLoadingMore || loading.value) return
    pagination.isLoadingMore = true
    pagination.currentPage++
    searchForm.pageNum = pagination.currentPage
    await fetchXiaochanList(false)
  }
}

function retryLoadMore() {
  loadError.value = false
  loadNextPage()
}

function handleBook(store: any) {
  currentNotifyStore.value = store
  notifyConfigForm.startHour = 8
  notifyConfigForm.endHour = 22
  notifyConfigForm.intervalMinutes = 5
  notifyConfigForm.weeks = ['1', '2', '3', '4', '5', '6', '7']
  notifyConfigForm.cron = ''
  notifyConfigCronCollapseActive.value = []
  notifyConfigVisible.value = true
}

function canApply(store: any) {
  if (store.historical || store.leftNumber == null || store.leftNumber <= 0) return false
  const now = new Date()
  const currentTime =
    now.getHours().toString().padStart(2, '0') + ':' + now.getMinutes().toString().padStart(2, '0')
  return currentTime >= store.startTime && currentTime <= store.endTime
}

function getCurrentLocation() {
  if (navigator.geolocation) {
    navigator.geolocation.getCurrentPosition(
      async (position) => {
        // 已有保存/选中的地址时不再用设备定位覆盖：onMounted 里本函数与
        // loadDefaultAddress() 并发执行，两者都会触发 handleSearch，
        // 旧行为会导致双请求竞态，且定位回调偏慢时把用户保存的地址坐标冲掉。
        if (selectedAddress.value || selectedAddressId.value) {
          return
        }
        const lat = position.coords.latitude
        const lng = position.coords.longitude
        searchForm.latitude = lat.toString()
        searchForm.longitude = lng.toString()
        try {
          const rev = await reverseGeocodeCoords(lat.toString(), lng.toString())
          if (rev && rev.cityCode) {
            searchForm.cityCode = parseInt(rev.cityCode)
          }
        } catch (_) {}
        meituanSearchForm.latitude = searchForm.latitude
        meituanSearchForm.longitude = searchForm.longitude
        waimaiSearchForm.latitude = searchForm.latitude
        waimaiSearchForm.longitude = searchForm.longitude
        xiaoxiaoSearchForm.latitude = searchForm.latitude
        xiaoxiaoSearchForm.longitude = searchForm.longitude
        await handleSearch()
      },
      () => {
        // ignore geolocation error
      },
    )
  }
}

function goToAddressPage() {
  router.push('/location')
}

// 定位当前位置：GPS -> 后端逆地理编码 -> 复用搜索结果同款「保存并切换」链路。
// 本站是 HTTP，Chrome/Edge 对浏览器定位 API 直接判拒绝（仅 HTTPS 弹授权），
// 所以 GPS 失败/被拒后不报错，自动退到免授权的 IP 粗定位（城市级，市中心坐标）。
// 两路都失败才提示；逆编码失败时 GPS 兜底为「我的位置 + 坐标」。
async function locateCurrentPosition() {
  if (locating.value) return
  locating.value = true
  try {
    let geoError: any = null
    let located: any = null
    let gpsLat = ''
    let gpsLng = ''
    try {
      const position = await getCurrentPosition()
      gpsLat = position.coords.latitude.toString()
      gpsLng = position.coords.longitude.toString()
      located = await reverseGeocodeCoords(gpsLat, gpsLng)
    } catch (e) {
      geoError = e
    }

    let viaIp = false
    if (!located) {
      located = await ipLocateAddress()
      viaIp = !!located
    }

    if (!located) {
      if (geoError) {
        // GPS 本身就失败（权限被拒/超时），IP 兜底也不可用
        const code = geoError?.code ?? geoError?.PERMISSION_DENIED
        if (code === 1) {
          ElMessage.warning('定位权限被拒绝，且网络定位不可用，请手动选择地址')
        } else if (code === 3) {
          ElMessage.warning('定位超时，且网络定位不可用，请手动选择地址')
        } else {
          ElMessage.warning('定位失败，请手动选择地址')
        }
        return
      }
      // GPS 成功但逆编码与 IP 定位都挂了：原始坐标 + 默认城市码顶上，功能不断
      located = {
        title: '我的位置',
        address: `经纬度 ${gpsLng},${gpsLat}`,
        latitude: gpsLat,
        longitude: gpsLng,
        cityCode: defaultCityCode,
      }
    }
    if (viaIp) {
      // 让用户知道这比 GPS 粗：定位到的是城市中心
      ElMessage.info(`浏览器精确定位不可用，已按网络位置定位到${located.city || located.province}`)
    }

    // GPS 噪声按 100 米去重；IP 定位是城市中心点、距离用户可达几公里，改按名称精确复用
    const nearby = addressOptions.value.find(
      (a: any) =>
        a._isLocalAddress &&
        (viaIp
          ? a.name === located.title
          : distanceMeters(a.latitude, a.longitude, located.latitude, located.longitude) < 100),
    )
    if (nearby) {
      await handleDrawerAddressSelect(nearby)
      return
    }

    await handleDrawerAddressSelect({
      ...located,
      name: located.title || located.name || '我的位置',
      _isSearchResult: true,
    })
  } finally {
    locating.value = false
  }
}

// 坐标 -> 地址（后端走上游腾讯 Geocoder），失败返回 null
async function reverseGeocodeCoords(lat: string, lng: string): Promise<any | null> {
  try {
    const response = await api.get('/api/location/reverseGeocode', {
      latitude: lat,
      longitude: lng,
      cityCode: searchForm.cityCode || defaultCityCode,
    })
    return response.data.success && response.data.data ? response.data.data : null
  } catch {
    return null
  }
}

// 客户端网络 IP -> 城市级位置（免授权兜底），失败返回 null
async function ipLocateAddress(): Promise<any | null> {
  try {
    const response = await api.get('/api/location/ipLocate')
    return response.data.success && response.data.data ? response.data.data : null
  } catch {
    return null
  }
}

// 球面距离（米，Haversine）：定位结果与已存地址的去重比对，精度要求不高
function distanceMeters(lat1: any, lng1: any, lat2: any, lng2: any): number {
  const lat1n = Number(lat1)
  const lng1n = Number(lng1)
  const lat2n = Number(lat2)
  const lng2n = Number(lng2)
  if ([lat1n, lng1n, lat2n, lng2n].some((n) => !Number.isFinite(n))) return Infinity
  const r = 6371000
  const rad = (d: number) => (d * Math.PI) / 180
  const dLat = rad(lat2n - lat1n)
  const dLng = rad(lng2n - lng1n)
  const s =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(rad(lat1n)) * Math.cos(rad(lat2n)) * Math.sin(dLng / 2) ** 2
  return 2 * r * Math.asin(Math.sqrt(s))
}

async function searchAddresses(keyword: string) {
  if (!keyword || keyword.trim().length < 2) {
    await loadLocalAddresses()
    return
  }

  addressLoading.value = true

  try {
    const cityCode = selectedAddress.value?.cityCode || defaultCityCode
    const response = await api.get('/api/location/searchAddress', {
      keyword: keyword.trim(),
      cityCode: cityCode,
    })
    if (response.data.success) {
      const searchResults = response.data.data || []
      searchResults.forEach((addr: any) => {
        addr._isSearchResult = true
        if (!addr.name && addr.title) {
          addr.name = addr.title
        }
      })
      addressOptions.value = searchResults
    } else {
      ElMessage.error(response.data.msg || '地址搜索失败')
      addressOptions.value = []
    }
  } catch {
    /* 错误已由拦截器统一提示 */
    addressOptions.value = []
  } finally {
    addressLoading.value = false
  }
}

async function loadLocalAddresses() {
  try {
    const response = await api.get('/api/location')
    if (response.data.success && response.data.data) {
      const localAddresses = response.data.data
      localAddresses.forEach((addr: any) => {
        addr._isLocalAddress = true
      })
      addressOptions.value = localAddresses
    }
  } catch {
    // ignore
  }
}

async function handleAddressChange(selAddressId: string) {
  if (selAddressId) {
    const addr = findAddressById(selAddressId)
    if (addr) {
      selectedAddress.value = addr
      selectedAddressId.value = String(addr.id)
      const cityCodeNum = parseInt(addr.cityCode) || defaultCityCode
      searchForm.cityCode = cityCodeNum
      searchForm.latitude = addr.latitude
      searchForm.longitude = addr.longitude

      const parsedId = Number(addr.id)
      const safeLocId = (parsedId && Number.isSafeInteger(parsedId) && parsedId > 0 && parsedId < 2147483647)
        ? parsedId
        : null
      searchForm.locationId = safeLocId
      meituanSearchForm.latitude = addr.latitude
      meituanSearchForm.longitude = addr.longitude
      meituanSearchForm.locationId = safeLocId
      waimaiSearchForm.latitude = addr.latitude
      waimaiSearchForm.longitude = addr.longitude
      waimaiSearchForm.locationId = safeLocId
      xiaoxiaoSearchForm.latitude = addr.latitude
      xiaoxiaoSearchForm.longitude = addr.longitude
      xiaoxiaoSearchForm.locationId = safeLocId

      saveSelectedAddressId(selAddressId)
      // 切换地址时立即清空旧数据并重置分页
      storeList.value = []
      resetStackResults()
      pagination.currentPage = 1
      searchForm.pageNum = 1
      meituanHasNextPage.value = true
      waimaiHasNextPage.value = true
      xiaoxiaoHasNextPage.value = true
      await handleSearch(true)
    }
  } else {
    invalidateListRequests()
    selectedAddress.value = null
    selectedAddressId.value = null
    searchForm.cityCode = null
    searchForm.latitude = ''
    searchForm.longitude = ''
    searchForm.locationId = null
    meituanSearchForm.latitude = ''
    meituanSearchForm.longitude = ''
    meituanSearchForm.locationId = null
    waimaiSearchForm.latitude = ''
    waimaiSearchForm.longitude = ''
    waimaiSearchForm.locationId = null
    xiaoxiaoSearchForm.latitude = ''
    xiaoxiaoSearchForm.longitude = ''
    xiaoxiaoSearchForm.locationId = null
    storeList.value = []
    resetStackResults()
    loadError.value = false
    localStorage.removeItem('selectedAddressId')
  }
}

async function handleDrawerAddressSelect(address: any) {
  if (!address) return

  if (address._isSearchResult) {
    // 检查此搜索地址是否已存在于本地已保存的地址中
    const existing = addressOptions.value.find(
      (a: any) =>
        a._isLocalAddress &&
        (String(a.id) === String(address.id) ||
          (a.latitude === address.latitude && a.longitude === address.longitude)),
    )
    if (existing) {
      selectedAddressId.value = String(existing.id)
      await handleAddressChange(String(existing.id))
      addressPopoverVisible.value = false
      return
    }

    // 自动保存为当前用户的本地地址，分配规范数据库 ID，避免未持久化与溢出异常
    try {
      const locName = (address.name || address.title || address.address || '我的位置').trim()
      const locAddr = (address.address || address.title || address.name || locName).trim()
      const cityCodeNum = address.cityCode || selectedAddress.value?.cityCode || defaultCityCode
      const saveRes = await api.post('/api/location', {
        name: locName || '我的位置',
        address: locAddr || '详细地址',
        cityCode: cityCodeNum,
        latitude: String(address.latitude),
        longitude: String(address.longitude),
      })
      if (saveRes.data && saveRes.data.success) {
        const newId = saveRes.data.data
        await loadLocalAddresses()
        selectedAddressId.value = String(newId)
        await handleAddressChange(String(newId))
        ElMessage.success(`已切换并保存地址: ${locName}`)
      } else {
        ElMessage.error(saveRes.data?.msg || '保存地址失败')
      }
    } catch {
      ElMessage.error('切换地址失败，请稍后重试')
    }
    addressPopoverVisible.value = false
    return
  }

  selectedAddressId.value = String(address.id)
  await handleAddressChange(String(address.id))
  addressPopoverVisible.value = false
}

function handleAddressSearchInput(keyword: string) {
  if (addressSearchTimer) clearTimeout(addressSearchTimer)
  addressSearchTimer = setTimeout(() => {
    searchAddresses(keyword)
  }, 300)
}

async function loadDefaultAddress() {
  try {
    const response = await api.get('/api/location')
    if (!isCurrentSession()) return
    if (response.data.success && response.data.data && response.data.data.length > 0) {
      addressOptions.value = response.data.data

      const savedId = getSavedAddressId()
      if (savedId) {
        const foundAddress = findAddressById(savedId)
        if (foundAddress) {
          selectedAddressId.value = String(savedId)
          selectedAddress.value = foundAddress
          searchForm.cityCode = parseInt(foundAddress.cityCode) || defaultCityCode
          searchForm.latitude = foundAddress.latitude
          searchForm.longitude = foundAddress.longitude
          const parsedFoundId = Number(foundAddress.id)
          const safeFoundId = (parsedFoundId && Number.isSafeInteger(parsedFoundId) && parsedFoundId > 0 && parsedFoundId < 2147483647) ? parsedFoundId : null
          searchForm.locationId = safeFoundId
          meituanSearchForm.latitude = searchForm.latitude
          meituanSearchForm.longitude = searchForm.longitude
          meituanSearchForm.locationId = safeFoundId
          waimaiSearchForm.latitude = searchForm.latitude
          waimaiSearchForm.longitude = searchForm.longitude
          waimaiSearchForm.locationId = safeFoundId
          xiaoxiaoSearchForm.latitude = searchForm.latitude
          xiaoxiaoSearchForm.longitude = searchForm.longitude
          xiaoxiaoSearchForm.locationId = safeFoundId
          handleSearch()
          return
        } else {
          localStorage.removeItem('selectedAddressId')
        }
      }

      // 优先选择用户真实添加/非初始泰州种子的地址，若无才选第一项
      const firstAddress = addressOptions.value.find((a: any) => a.id !== 1 && !(a.name && a.name.includes('泰州海陵'))) || addressOptions.value[0]
      if (firstAddress && (firstAddress.id === 1 || (firstAddress.name && firstAddress.name.includes('泰州海陵')))) {
        ElMessage.info({
          message: '提示：当前生效地址为初始示例位置（泰州海陵）。若需监控或查看您本地的优惠，请点击左上角切换为您所在城市的实际地址！',
          duration: 6000,
          showClose: true
        })
      }
      selectedAddressId.value = String(firstAddress.id)
      selectedAddress.value = firstAddress
      searchForm.cityCode = parseInt(firstAddress.cityCode) || defaultCityCode
      searchForm.latitude = firstAddress.latitude
      searchForm.longitude = firstAddress.longitude
      const parsedFirstId = Number(firstAddress.id)
      const safeFirstId = (parsedFirstId && Number.isSafeInteger(parsedFirstId) && parsedFirstId > 0 && parsedFirstId < 2147483647) ? parsedFirstId : null
      searchForm.locationId = safeFirstId
      meituanSearchForm.latitude = searchForm.latitude
      meituanSearchForm.longitude = searchForm.longitude
      meituanSearchForm.locationId = safeFirstId
      waimaiSearchForm.latitude = searchForm.latitude
      waimaiSearchForm.longitude = searchForm.longitude
      waimaiSearchForm.locationId = safeFirstId
      xiaoxiaoSearchForm.latitude = searchForm.latitude
      xiaoxiaoSearchForm.longitude = searchForm.longitude
      xiaoxiaoSearchForm.locationId = safeFirstId
      saveSelectedAddressId(String(firstAddress.id))
      handleSearch()
    } else {
      showCreateAddressPrompt()
    }
  } catch (e: any) {
    if (!isCurrentSession()) return
    // 401 = 未登录/token 失效，拦截器正静默送用户去登录页：不弹错、不进游客欢迎流程
    if (e?.response?.status !== 401) {
      ElMessage.error('获取地址列表失败')
      showCreateAddressPrompt()
    }
  }
}

function showCreateAddressPrompt() {
  searchForm.cityCode = defaultCityCode
  searchForm.latitude = '32.478346'
  searchForm.longitude = '119.940028'
  meituanSearchForm.latitude = searchForm.latitude
  meituanSearchForm.longitude = searchForm.longitude
  waimaiSearchForm.latitude = searchForm.latitude
  waimaiSearchForm.longitude = searchForm.longitude
  xiaoxiaoSearchForm.latitude = searchForm.latitude
  xiaoxiaoSearchForm.longitude = searchForm.longitude
  handleSearch()
  ElMessage.info({
    message: '欢迎使用！点击左上角【选择地址】即可切换为您所在的城市与小区',
    duration: 5000,
  })
}

function saveSelectedAddressId(addressId: string) {
  try {
    localStorage.setItem('selectedAddressId', addressId)
  } catch {
    // ignore
  }
}

function getAddressDisplayName(address: any) {
  return address.name || address.title || '未知地址'
}

function getSavedAddressId() {
  try {
    return localStorage.getItem('selectedAddressId')
  } catch {
    return null
  }
}

function findAddressById(addressId: string) {
  if (!addressId || !addressOptions.value.length) {
    return null
  }
  return addressOptions.value.find((addr: any) => String(addr.id) === String(addressId))
}

function formatStoreName(name: string) {
  if (!name) return ''
  const idx = name.search(/[(\uff08]/)
  return idx > 0 ? name.slice(0, idx).trim() : name.trim()
}

function handleRecord(store: any) {
  router.push({
    path: '/store-inventory',
    query: {
      uniqueId: store.uniqId,
      name: store.name,
      locationId: searchForm.locationId ?? undefined,
      storeType: store.storeTypeEnum || undefined,
    },
  })
}

// 屏蔽门店：写入用户忽略名单，各平台列表/搜索/叠加页/监控推送都不再出现
// 防抖：屏蔽请求在途时忽略重复点击
const ignoringStores = new Set<string>()

async function handleIgnore(store: any) {
  if (!homeSessionToken || !isCurrentSession()) return
  const key = String(store.uniqId ?? '')
  if (ignoringStores.has(key)) return
  try {
    await ElMessageBox.confirm(
      `屏蔽后「${store.name}」将从你的所有列表、搜索、叠加页与监控推送中消失。可在「监控管理」页解除屏蔽。`,
      '屏蔽门店',
      { confirmButtonText: '屏蔽', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  if (!isCurrentSession()) return
  ignoringStores.add(key)
  try {
    await api.post('/api/xiaochan/ignore', { storeId: store.uniqId, storeName: store.name, type: store.type }, {
      headers: { token: homeSessionToken },
    })
    if (!isCurrentSession()) return
    ElMessage.success('已屏蔽：' + store.name)
    storeList.value = storeList.value.filter((g: any) => g.primary?.uniqId !== store.uniqId)
  } catch {
    // 拦截器已弹错误提示
  } finally {
    ignoringStores.delete(key)
  }
}

function handleOtherSearch(activity: any) {
  currentOtherSearchActivity.value = activity
  otherSearchKeyword.value = activity.name || formatStoreName(activity.name)
  otherSearchResults.value = []
  otherSearchDone.value = false
  otherSearchVisible.value = true
  executeOtherSearch()
}

async function executeOtherSearch() {
  if (!otherSearchKeyword.value.trim()) {
    ElMessage.warning('请输入搜索关键词')
    return
  }
  otherSearchLoading.value = true
  otherSearchResults.value = []
  otherSearchDone.value = false
  try {
    const response = await api.post('/api/store/search', {
      name: otherSearchKeyword.value.trim(),
      cityCode: searchForm.cityCode || defaultCityCode,
      latitude: searchForm.latitude,
      longitude: searchForm.longitude,
      locationId: searchForm.locationId || null,
      storeTypeEnum: currentOtherSearchActivity.value?.storeTypeEnum || null,
      uniqId: currentOtherSearchActivity.value?.uniqId || null,
    })
    if (response.data.success) {
      otherSearchResults.value = response.data.data || []
    } else {
      ElMessage.error(response.data.msg || '查询失败')
    }
  } catch {
    /* 错误已由拦截器统一提示 */
  } finally {
    otherSearchLoading.value = false
    otherSearchDone.value = true
  }
}

function handleDialogClose() {
  notifyConfigVisible.value = false
  currentNotifyStore.value = null
  notifyConfigFormRef.value?.resetFields()
  notifyConfigForm.startHour = 8
  notifyConfigForm.endHour = 22
  notifyConfigForm.intervalMinutes = 5
  notifyConfigForm.weeks = ['1', '2', '3', '4', '5', '6', '7']
  notifyConfigForm.cron = ''
  notifyConfigForm.remindFrequency = 'ONCE'
  notifyConfigCronCollapseActive.value = []
}

async function handleNotifyConfigSave() {
  try {
    await notifyConfigFormRef.value?.validate()
  } catch {
    return
  }

  if (!currentNotifyStore.value) {
    ElMessage.error('门店信息丢失，请重新操作')
    return
  }

  if (!selectedAddress.value || !selectedAddress.value.id) {
    ElMessage.error('请先选择地址')
    return
  }

  notifyConfigSaving.value = true

  try {
    const trimmedCron = notifyConfigForm.cron ? notifyConfigForm.cron.trim() : ''
    const configData: any = {
      type: 'STORE_ACTIVITY',
      locationId: selectedAddress.value.id,
      cron: trimmedCron || null,
      startHour: trimmedCron ? (notifyConfigForm.startHour ?? null) : notifyConfigForm.startHour,
      endHour: trimmedCron ? (notifyConfigForm.endHour ?? null) : notifyConfigForm.endHour,
      intervalMinutes: trimmedCron ? null : (notifyConfigForm.intervalMinutes || 5),
      weeks: trimmedCron
        ? (notifyConfigForm.weeks.length > 0 ? notifyConfigForm.weeks.join(',') : null)
        : notifyConfigForm.weeks.join(','),
      storeExtNotifyConfig: {
        storeInfo: {
          name: currentNotifyStore.value.name,
          uniqId: currentNotifyStore.value.uniqId,
          storeTypeEnum: currentNotifyStore.value.storeTypeEnum,
          type: currentNotifyStore.value.type,
          icon: currentNotifyStore.value.icon,
          distance: currentNotifyStore.value.distanceStr,
        },
        remindFrequency: notifyConfigForm.remindFrequency,
      },
    }
    const response = await api.post('/api/notify/config', configData)
    if (response.data.success) {
      ElMessage.success('监控配置保存成功!')
      handleDialogClose()
    } else {
      ElMessage.error(response.data.msg || '保存失败')
    }
  } catch {
    /* 错误已由拦截器统一提示 */
  } finally {
    notifyConfigSaving.value = false
  }
}

function loadSavedAddress() {
  const savedId = getSavedAddressId()
  if (savedId) {
    // Address restore handled in loadDefaultAddress
  }
}

onMounted(async () => {
  document.addEventListener('visibilitychange', refresh.visibilityChanged)
  // 等待认证完成
  await authState?.waitForAuth()
  if (!isCurrentSession()) return
  loadSavedAddress()
  await loadDefaultAddress()
  if (!isCurrentSession()) return
  if (!selectedAddress.value && !selectedAddressId.value) {
    getCurrentLocation()
  }
  initScrollObserver()
})

// 首页由 KeepAlive 缓存，从监控等页面返回时不能停留在上次的免单空列表。
onActivated(() => {
  if (activeTab.value === 'stackRebate' && !allStackOffers.value && selectedAddress.value && isCurrentSession()) {
    refresh.reset()
    refresh.resume()
    return setAvailabilityFilter('ALL')
  }
  refresh.resume()
})

onDeactivated(refresh.pause)

onBeforeUnmount(() => {
  if (typeof document !== 'undefined') document.removeEventListener('visibilitychange', refresh.visibilityChanged)
  disposed = true
  invalidateListRequests()
  if (addressSearchTimer) clearTimeout(addressSearchTimer)
  if (scrollObserver) {
    scrollObserver.disconnect()
  }
})

const expandedRatioCompare = ref<Record<number, boolean>>({})
function toggleRatioCompare(idx: number) {
  expandedRatioCompare.value[idx] = !expandedRatioCompare.value[idx]
}
</script>

<template>
  <div class="home-page">
    <!-- Sticky header search area -->
    <div class="header">
      <!-- 类型切换 Tab -->
      <div class="tab-bar">
        <div
          class="tab-item tab-special"
          :class="{ active: activeTab === 'stackRebate' }"
          @click="handleTabChange('stackRebate')"
        ><span class="tab-label-full">🔥 满减+比例叠加</span><span class="tab-label-short">🔥 叠加</span></div>
        <div
          class="tab-item"
          :class="{ active: activeTab === 'xiaochan' }"
          @click="handleTabChange('xiaochan')"
        >小蚕满减</div>
        <div
          class="tab-item"
          :class="{ active: activeTab === 'meituan' }"
          @click="handleTabChange('meituan')"
        >小蚕赏金</div>
        <div
          class="tab-item"
          :class="{ active: activeTab === 'waimai' }"
          @click="handleTabChange('waimai')"
        >歪麦</div>
        <div
          class="tab-item"
          :class="{ active: activeTab === 'xiaoxiao' }"
          @click="handleTabChange('xiaoxiao')"
        >晓晓</div>
        <div
          class="tab-item"
          :class="{ active: activeTab === 'favorite' }"
          @click="handleTabChange('favorite')"
        >收藏门店</div>
      </div>

      <!-- Top bar: address + location icon -->
      <div class="header-top">
        <div class="address-trigger" @click="addressPopoverVisible = true">
          <svg class="loc-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
            <path d="M21 10c0 7-9 13-9 13s-9-6-9-13a9 9 0 0 1 18 0z"/>
            <circle cx="12" cy="10" r="3"/>
          </svg>
          <span class="address-text">{{ selectedAddress ? getAddressDisplayName(selectedAddress) : '选择地址' }}</span>
          <svg class="arrow-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
            <polyline points="6 9 12 15 18 9"/>
          </svg>
        </div>
        <!-- 地址旁的定位快捷按钮：一键定位并切换门店。HTTP 站点下浏览器定位会被
             Chrome/Edge 直接拒绝，函数内部自动退化为免授权的 IP 粗定位 -->
        <div class="header-locate-btn" :class="{ locating }" @click="locateCurrentPosition">
          <svg class="locate-svg" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="14" height="14">
            <polygon points="3 11 22 2 13 21 11 13 3 11"/>
          </svg>
          <span>定位</span>
        </div>
        <!-- 右上角筛选栏：全部 / 可抢 / 不可抢 -->
        <div
          v-if="activeTab === 'xiaochan'"
          class="filter-dropdown-wrapper"
        >
          <el-dropdown trigger="click" @command="handleAvailabilitySelect">
            <div
              class="filter-toggle-btn"
              :class="{
                'filter-active-avail': searchForm.availabilityFilter === 'AVAILABLE',
                'filter-active-unavail': searchForm.availabilityFilter === 'UNAVAILABLE'
              }"
            >
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="14" height="14">
                <polygon points="22 3 2 3 10 12.46 10 19 14 21 14 12.46 22 3"/>
              </svg>
              <span>{{ getAvailabilityFilterLabel(searchForm.availabilityFilter) }}</span>
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="12" height="12" class="arrow-down-icon">
                <polyline points="6 9 12 15 18 9"/>
              </svg>
            </div>
            <template #dropdown>
              <el-dropdown-menu class="filter-popover-menu">
                <el-dropdown-item command="ALL" :class="{ 'is-selected': searchForm.availabilityFilter === 'ALL' }">
                  <span class="dot-indicator dot-all"></span> 全部（可抢 + 不可抢）
                </el-dropdown-item>
                <el-dropdown-item command="AVAILABLE" :class="{ 'is-selected': searchForm.availabilityFilter === 'AVAILABLE' }">
                  <span class="dot-indicator dot-green"></span> 仅看可抢（有名额）
                </el-dropdown-item>
                <el-dropdown-item command="UNAVAILABLE" :class="{ 'is-selected': searchForm.availabilityFilter === 'UNAVAILABLE' }">
                  <span class="dot-indicator dot-red"></span> 仅看不可抢（已抢光）
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </div>

      <!-- Search input - capsule style -->
      <div class="search-bar">
        <svg class="search-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
          <circle cx="11" cy="11" r="8"/>
          <line x1="21" y1="21" x2="16.65" y2="16.65"/>
        </svg>
        <input
          v-model="currentSearchName"
          class="search-input-native"
          type="search"
          placeholder="搜索门店名称"
          enterkeyhint="search"
          @focus="searchInputFocused = true"
          @blur="onSearchInputBlur"
          @keyup.enter="handleSearch()"
        />
        <div v-if="currentSearchName" class="search-clear" @click="currentSearchName = ''; handleSearch()">
          <svg viewBox="0 0 24 24" fill="currentColor" width="18" height="18">
            <path d="M12 2C6.47 2 2 6.47 2 12s4.47 10 10 10 10-4.47 10-10S17.53 2 12 2zm5 13.59L15.59 17 12 13.41 8.41 17 7 15.59 10.59 12 7 8.41 8.41 7 12 10.59 15.59 7 17 8.41 13.41 12 17 15.59z"/>
          </svg>
        </div>
        <div class="search-btn" @click="handleSearch()">
          搜索
        </div>
      </div>

      <!-- Search history dropdown -->
      <div v-if="searchInputFocused && searchHistory.length > 0" class="search-history">
        <div class="search-history-header">
          <span class="search-history-title">历史搜索</span>
          <span class="search-history-clear" @mousedown.prevent="clearSearchHistory">清空</span>
        </div>
        <div class="search-history-tags">
          <span
            v-for="(item, index) in searchHistory"
            :key="index"
            class="search-history-tag"
            @mousedown.prevent="applySearchHistory(item)"
          >{{ item }}</span>
        </div>
      </div>

      <!-- Sort chips - horizontal scroll（小蚕满减显示） -->
      <div v-if="activeTab === 'xiaochan'" class="sort-chips">
        <div
          class="chip"
          :class="{ active: searchForm.orderType === 1 }"
          @click="handleSort(1)"
        >距离优先</div>
        <div
          class="chip"
          :class="{ active: searchForm.orderType === 2 }"
          @click="handleSort(2)"
        >返现最高</div>
        <div
          class="chip"
          :class="{ active: searchForm.orderType === 3 }"
          @click="handleSort(3)"
        >返现比例</div>
      </div>
    </div>

    <!-- Address selection popover / drawer -->
    <teleport to="body">
      <transition name="drawer-fade">
        <div v-if="addressPopoverVisible" class="address-drawer-mask" @click.self="addressPopoverVisible = false">
          <transition name="drawer-slide">
            <div v-if="addressPopoverVisible" class="address-drawer">
              <div class="drawer-header">
                <span class="drawer-title">选择地址</span>
                <div class="drawer-close" @click="addressPopoverVisible = false">
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="20" height="20">
                    <line x1="18" y1="6" x2="6" y2="18"/><line x1="6" y1="6" x2="18" y2="18"/>
                  </svg>
                </div>
              </div>
              <div class="drawer-search">
                <el-input
                  v-model="addressSearchKeyword"
                  placeholder="搜索地址关键词"
                  clearable
                  @input="handleAddressSearchInput"
                  prefix-icon="Search"
                />
              </div>
              <div class="drawer-list">
                <div v-if="addressLoading" class="drawer-loading">
                  <el-icon class="is-loading" :size="20"><i class="el-icon-loading" /></el-icon>
                  <span>搜索中...</span>
                </div>
                <div
                  v-else-if="addressOptions.length === 0"
                  class="drawer-empty"
                >暂无地址，请搜索或前往添加</div>
                <div
                  v-for="address in addressOptions"
                  :key="address.id"
                  class="drawer-addr-item"
                  :class="{ selected: String(selectedAddressId) === String(address.id) }"
                  @click="handleDrawerAddressSelect(address)"
                >
                  <div class="addr-name">{{ getAddressDisplayName(address) }}</div>
                  <div class="addr-detail">{{ address.address }}</div>
                  <svg v-if="String(selectedAddressId) === String(address.id)" class="addr-check" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" width="18" height="18">
                    <polyline points="20 6 9 17 4 12"/>
                  </svg>
                </div>
              </div>
              <div class="drawer-footer">
                <div
                  class="drawer-locate-btn"
                  :class="{ disabled: locating }"
                  @click="locateCurrentPosition"
                >
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="16" height="16">
                    <polygon points="3 11 22 2 13 21 11 13 3 11"/>
                  </svg>
                  <span>{{ locating ? '定位中...' : '定位当前位置' }}</span>
                </div>
                <div class="drawer-add-btn" @click="goToAddressPage(); addressPopoverVisible = false">
                  + 管理地址
                </div>
              </div>
            </div>
          </transition>
        </div>
      </transition>
    </teleport>

    <!-- Content area -->
    <div class="content">
      <OfferRefreshPanel
        v-if="refreshStatus && (activeTab === 'stackRebate' || activeTab === 'xiaochan')"
        :key="refreshStatus.locationId" :status="refreshStatus" :saving="refreshSaving" :offline="refreshOffline"
        :channels="activeTab === 'stackRebate' ? poolStatus?.confirmedAt : undefined"
        :calculated-at="activeTab === 'stackRebate' ? poolStatus?.calculatedAt : undefined"
        @change="changeRefreshMode"
      />
      <div v-else-if="refreshOffline" class="pool-status-line" role="status">本机更新中断，名额待确认</div>
      <!-- 1. 满减+比例叠加 / 0元免单视图 -->
      <template v-if="activeTab === 'stackRebate'">
        <div class="stack-quick-filter" role="group" aria-label="叠加优惠筛选">
          <button type="button" class="filter-chip" :aria-pressed="allStackOffers"
            @click="setAvailabilityFilter('ALL')">全部叠加</button>
          <button type="button" class="filter-chip" :aria-pressed="stackAvailability === 'AVAILABLE'"
            @click="setAvailabilityFilter('AVAILABLE')">仅可抢</button>
          <button type="button" class="filter-chip" :aria-pressed="stackAvailability === 'UNAVAILABLE'"
            @click="setAvailabilityFilter('UNAVAILABLE')">不可抢</button>
          <button type="button" class="filter-chip chip-free" :aria-pressed="onlyFreeMeal"
            @click="toggleOnlyFreeMeal">仅 0 元免单</button>
        </div>
        <div v-if="poolStatus" class="pool-status-line" role="status">
          <template v-if="poolStatus.localFullCount != null && poolStatus.localRatioCount != null">
            <span class="pool-status-label">附近活动</span>
            <span>满减 {{ poolStatus.localFullCount }} 条</span>
            <span>比例返 {{ poolStatus.localRatioCount }} 条</span>
            <span class="pool-status-label">{{ displayedStackRebateList.length }} 家 · {{ stackPlans.length }} 种叠加方案</span>
          </template>
          <span v-for="issue in stackChannelWarnings" :key="issue" class="pool-chip pool-chip-warn">{{ issue }}</span>
          <button v-if="stackChannelWarnings.length" class="pool-refresh" @click="handleSearch()">重新查询</button>
        </div>

        <div v-if="stackRebateLoading" class="pool-status-line" role="status">
          {{ displayedStackRebateList.length ? '已找到 ' + displayedStackRebateList.length + ' 家，正在核对其余活动…' : '正在核对附近门店、返现金额和名额…' }}
        </div>
        <div v-if="stackRebateLoading && !displayedStackRebateList.length" class="loading-container">
          <div class="loading-skeleton" v-for="n in 3" :key="n">
            <div class="skeleton-avatar"></div>
            <div class="skeleton-info">
              <div class="skeleton-line w60"></div>
              <div class="skeleton-line w40"></div>
              <div class="skeleton-line w80"></div>
            </div>
          </div>
        </div>
        <div v-else-if="loadError" class="empty-state stack-empty" role="alert">
          <h3 class="empty-title">叠加优惠加载失败</h3>
          <button class="load-retry-btn" @click="handleSearch()">重新加载</button>
        </div>
        <div v-else-if="displayedStackRebateList.length === 0" class="empty-state stack-empty" role="status">
          <h3 class="empty-title">{{ stackEmptyTitle }}</h3>
          <p v-if="stackEmptyDetail" class="empty-desc">{{ stackEmptyDetail }}</p>
          <button v-if="onlyFreeMeal || stackAvailability !== 'ALL'" class="load-retry-btn" @click="setAvailabilityFilter('ALL')">查看全部叠加优惠</button>
          <button v-else-if="submittedStackKeyword" class="load-retry-btn" @click="setAvailabilityFilter('ALL')">清除店名</button>
          <button v-else-if="!stackChannelWarnings.length" class="load-retry-btn" @click="handleSearch()">重新查询</button>
        </div>
        <div v-else class="stack-rebate-list">
          <div
            v-for="(item, idx) in visibleStackRebateList"
            :key="item.shopKey"
            class="stack-card"
            :class="{ 'card-freemeal': item.isFreeMeal && item.bothAvailable && item.bothInTime, 'card-soldout': !item.bothAvailable || !item.bothInTime }"
          >
            <!-- 门店与预估净付 -->
            <div class="stack-header">
              <div class="store-info-left">
                <img v-if="item.icon" :src="item.icon" loading="lazy" decoding="async" class="store-mini-avatar" />
                <div>
                  <div class="store-title">{{ item.storeName }}</div>
                  <div class="store-title-row">
                    <span class="platform-tag-mt">美团</span>
                    <span class="distance-text">{{ item.distanceStr }}</span>
                    <button type="button" class="copy-btn" @click.stop="copyStoreName(item.storeName)" title="复制店名" aria-label="复制店名">
                      <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
                        <rect x="8" y="8" width="13" height="13" rx="3" />
                        <path d="M16 5a2 2 0 0 0-2-2H6a3 3 0 0 0-3 3v8a2 2 0 0 0 2 2" />
                      </svg>
                    </button>
                  </div>
                </div>
              </div>
              <div v-if="item.bothAvailable && item.bothInTime" class="stack-badge" :class="item.isFreeMeal ? 'badge-free' : 'badge-cheap'">
                {{ item.isFreeMeal ? '预估 0 元' : '预估 ¥' + Number(item.netCost).toFixed(2) }}
              </div>
              <div v-else class="stack-badge">{{ stackStockLabel(item) }}</div>
            </div>

            <!-- 核心：算式与叠加明细（含每一单的抢单时段） -->
            <div class="stack-calc-box">
              <div class="calc-row">
                <div class="calc-part">
                  <span class="part-label">{{ getStoreTypeName(item.xiaochanStore?.storeTypeEnum) || '满减' }}</span>
                  <span class="part-val">满{{ item.fullPayPrice }}返<strong class="text-green">{{ item.xcRebatePrice }}</strong>元</span>
                  <span class="part-time">{{ item.xcTimeRange || '全天' }}</span>
                  <span v-if="item.xiaochanStore?.rebateConditionStr" class="part-condition">{{ item.xiaochanStore.rebateConditionStr }}</span>
                  <span class="part-sub" :class="{ 'text-danger': !item.historical && item.xiaochanStore?.leftNumber === 0, 'text-success': !item.historical && (item.xiaochanStore?.leftNumber ?? 0) > 0 }">
                    {{ stackQuotaText(item.xiaochanStore?.leftNumber, item.historical) }}
                  </span>
                  <span v-if="item.xiaochanStore?.observedAt" class="part-time">{{ offerTime(item.xiaochanStore.observedAt) }} {{ item.historical ? '记录' : '确认' }}</span>
                </div>
                <span class="calc-plus">+</span>
                <div class="calc-part">
                  <span class="part-label">
                    {{ item.ratioPlatformName }}
                    <span v-if="!stackRebateLoading && item.bothAvailable && item.bothInTime && item.plans.length > 1 && item.selectedPlanIndex === 0" class="best-tag">优选</span>
                  </span>
                  <span class="part-val">返{{ Number(item.rebateRatio) }}% <strong class="text-green">约{{ item.ratioActualRebate }}元</strong></span>
                  <span class="part-time">{{ item.ratioTimeRange || '全天' }}</span>
                  <span v-if="item.ratioStore?.rebateConditionStr" class="part-condition">{{ item.ratioStore.rebateConditionStr }}</span>
                  <span class="part-sub" :class="{ 'text-danger': !item.historical && item.ratioStore?.leftNumber === 0, 'text-success': !item.historical && (item.ratioStore?.leftNumber ?? 0) > 0 }">
                    {{ stackQuotaText(item.ratioStore?.leftNumber, item.historical) }}
                  </span>
                  <span v-if="item.ratioStore?.observedAt" class="part-time">{{ offerTime(item.ratioStore.observedAt) }} {{ item.historical ? '记录' : '确认' }}</span>
                </div>
                <span class="calc-equal">=</span>
                <div class="calc-part result">
                  <span class="part-label">{{ item.historical ? '历史净付' : '预估净付' }}</span>
                  <span class="part-val" :class="{ 'val-free': item.isFreeMeal, 'val-cheap': !item.isFreeMeal }">
                    {{ item.netCost <= 0 ? '0' : Number(item.netCost).toFixed(2) }} 元
                  </span>
                  <span class="part-sub">共返 {{ Number(item.totalRebate).toFixed(2) }} 元</span>
                </div>
              </div>
              <p class="best-combo-tip">
                {{ item.historical ? '仅供参考，当前名额和返现金额未确认' : '按满减门槛估算，能否同享及实际返现以平台规则为准' }}
              </p>

              <!-- 切换整对活动，防止把不同满减档位的返现、时段和名额混在一起。 -->
              <div v-if="item.plans.length > 1" class="ratio-compare-section">
                <button type="button" class="compare-toggle-bar" :aria-expanded="!!expandedRatioCompare[idx]" @click="toggleRatioCompare(idx)">
                  <span class="toggle-title">同店 {{ item.plans.length }} 种叠加方案</span>
                  <span class="toggle-arrow">{{ expandedRatioCompare[idx] ? '▲ 收起' : '▼ 展开对比' }}</span>
                </button>
                <div v-if="expandedRatioCompare[idx]" class="compare-candidate-list">
                  <button
                    v-for="(cand, cIdx) in item.plans"
                    :key="cIdx"
                    type="button"
                    class="compare-candidate-item"
                    :aria-pressed="item.selectedPlanIndex === cIdx"
                    @click="selectStackPlan(idx, cIdx)"
                  >
                    <span class="cand-terms">
                      <strong>{{ getStoreTypeName(cand.xiaochanStore?.storeTypeEnum) || '满减' }} + {{ cand.ratioPlatformName }}</strong>
                      <span>满{{ cand.fullPayPrice }}返{{ cand.xcRebatePrice }} + 返{{ Number(cand.rebateRatio) }}%（约{{ cand.ratioActualRebate }}元）</span>
                    </span>
                    <span class="cand-cost-col">
                      <strong>{{ cand.historical ? '历史' : '净付' }} ¥{{ Math.max(0, Number(cand.netCost)).toFixed(2) }}</strong>
                      <span>{{ stackStockLabel(cand) }}</span>
                    </span>
                  </button>
                </div>
              </div>
            </div>

            <!-- 共同抢单时段协同条 -->
            <div class="stack-time-bar">
              <span class="time-bar-title">共同抢单时段</span>
              <strong class="time-bar-val">{{ item.commonTimeRange || '全天有效' }}</strong>
              <span v-if="item.bothAvailable && item.bothInTime" class="tag-status-in">可抢</span>
            </div>

            <!-- 底部操作：查看放单规律 & 抢单 -->
            <div class="stack-footer">
              <div class="stack-actions">
                <div class="schedule-btn" @click="handleRecord(item.xiaochanStore)" title="查看放单规律画像与预测">
                  ⚡ 放单预测
                </div>
                <div
                  class="fav-btn"
                  :class="{ 'is-favorited': isFavorite(item.xiaochanStore) }"
                  @click="handleFavoriteToggle(item.xiaochanStore)"
                  :title="isFavorite(item.xiaochanStore) ? '点击取消关注' : '点击关注该门店'"
                >
                  {{ isFavorite(item.xiaochanStore) ? '★ 已关注' : '⭐ 关注' }}
                </div>
              </div>
            </div>
          </div>
        </div>
        <div v-if="!stackRebateLoading && displayedStackRebateList.length > 0" class="scroll-loading-container">
          <div v-if="stackHasMore" class="load-more-trigger" ref="loadMoreTrigger">&nbsp;</div>
          <div v-else class="no-more-data">
            <span class="divider-line"></span>
            <span>共 {{ displayedStackRebateList.length }} 家 · {{ stackPlans.length }} 种叠加方案</span>
            <span class="divider-line"></span>
          </div>
        </div>
      </template>

      <!-- 2. 原生单平台门店列表视图 -->
      <template v-else>
        <!-- 数据来源提示条：上游受限时告诉用户当前数据从哪来，而不是莫名变少 -->
        <div v-if="(activeTab === 'xiaochan' || activeTab === 'meituan') && xiaochanSourceTip" class="xc-source-banner">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="14" height="14">
            <circle cx="12" cy="12" r="10"/><line x1="12" y1="8" x2="12" y2="12"/><line x1="12" y1="16" x2="12.01" y2="16"/>
          </svg>
          <span>{{ xiaochanSourceTip }}</span>
        </div>
        <!-- 收藏护航说明：收藏即自动监控 -->
        <div v-if="activeTab === 'favorite'" class="xc-source-banner banner-guard">
          <span>🛡️ 收藏护航已开启：关注的门店出现放单、低价（净付 ≤ 5 元）或 0 元免单时，自动推送微信提醒（需先绑定微信推送）</span>
        </div>
        <!-- Loading state -->
        <div v-if="loading" class="loading-container">
          <div class="loading-skeleton" v-for="n in 3" :key="n">
            <div class="skeleton-avatar"></div>
            <div class="skeleton-info">
              <div class="skeleton-line w60"></div>
              <div class="skeleton-line w40"></div>
              <div class="skeleton-line w80"></div>
            </div>
          </div>
        </div>

        <div v-else-if="loadError && storeList.length === 0" class="empty-state" role="alert">
          <h3 class="empty-title">店铺信息加载失败</h3>
          <p class="empty-desc">这次查询没有完成，请稍后重试。</p>
          <button class="load-retry-btn" @click="handleSearch()">重新加载</button>
        </div>

        <!-- Empty state -->
        <div v-else-if="storeList.length === 0" class="empty-state">
          <div class="empty-illustration">
            <svg viewBox="0 0 120 120" fill="none" width="100" height="100">
              <circle cx="60" cy="60" r="50" fill="#f0f2f5"/>
              <rect x="35" y="45" width="50" height="35" rx="4" fill="#d9dce1"/>
              <rect x="40" y="38" width="40" height="8" rx="3" fill="#c4c7cc"/>
              <circle cx="50" cy="58" r="4" fill="#a0a3a8"/>
              <circle cx="70" cy="58" r="4" fill="#a0a3a8"/>
              <path d="M48 68 q12 8 24 0" stroke="#a0a3a8" stroke-width="2" fill="none"/>
            </svg>
          </div>
          <h3 class="empty-title">{{ activeTab === 'xiaochan' ? xcEmptyTitle : '暂无门店信息' }}</h3>
          <p v-if="activeTab === 'xiaoxiao'" class="empty-desc">
            晓晓平台在未登录状态下仅返回模拟占位假数据。若未配置或 token 已失效，请点击下方按钮直接配置抓包获取的最新 token。
          </p>
          <div v-if="activeTab === 'xiaoxiao'" class="empty-action" style="margin-top: 14px;">
            <el-button type="primary" size="default" round @click="openXiaoxiaoConfig">
              去配置晓晓令牌
            </el-button>
          </div>
          <p v-else-if="activeTab !== 'xiaochan' || !xiaochanSourceTip" class="empty-desc">试试切换地址或调整搜索条件</p>
        </div>

        <!-- Store list -->
        <div v-else class="store-list">
        <div
          v-for="group in groupedStoreList"
          :key="group.uniqId"
          class="store-card"
          :class="{ 'sold-out': !group.hasAvailable }"
        >
          <!-- Card header: shared store info -->
          <div class="card-main">
            <div class="store-avatar">
              <img v-if="group.primary.icon" :src="group.primary.icon" :alt="group.primary.name" loading="lazy" decoding="async" />
              <span v-else class="avatar-letter">{{ group.primary.name.charAt(0) }}</span>
            </div>
            <div class="store-body">
              <div class="store-name-row">
                <span class="store-name">{{ group.primary.name }}</span>
                <span class="copy-btn" @click.stop="copyStoreName(group.primary.name)" title="复制门店名称">
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="14" height="14">
                    <rect x="9" y="9" width="13" height="13" rx="2" ry="2"/>
                    <path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"/>
                  </svg>
                </span>
                <span class="favorite-btn" :class="{ active: isFavorite(group.primary) }" @click.stop="handleFavoriteToggle(group.primary)" title="收藏">
                  <svg viewBox="0 0 24 24" fill="currentColor" width="14" height="14">
                    <path v-if="isFavorite(group.primary)" d="M12 17.27L18.18 21l-1.64-7.03L22 9.24l-7.19-.61L12 2 9.19 8.63 2 9.24l5.46 4.73L5.82 21z"/>
                    <path v-else d="M12 17.27L18.18 21l-1.64-7.03L22 9.24l-7.19-.61L12 2 9.19 8.63 2 9.24l5.46 4.73L5.82 21 12 17.27z" fill="none" stroke="currentColor" stroke-width="1.5"/>
                  </svg>
                </span>
              </div>
              <div class="store-meta-row">
                <div class="store-meta-left">
                  <span class="distance-tag">{{ group.primary.distanceStr }}</span>
                  <span :class="getPlatformClass(group.primary.type)" class="badge">{{ getPlatformName(group.primary.type) }}</span>
                  <span class="badge store-type-badge">{{ getStoreTypeName(group.primary.storeTypeEnum) }}</span>
                </div>
                <div class="store-meta-actions">
                  <div
                    v-if="group.primary.storeTypeEnum !== 'XC_MTSJ' && group.primary.storeTypeEnum !== 'WM_MTSJ' && group.primary.storeTypeEnum !== 'XX_MTSJ'"
                    class="store-action-pill pill-notify"
                    @click.stop="handleBook(group.primary)"
                    title="设置放单/到货监控提醒"
                  >
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="13" height="13">
                      <path d="M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9"/>
                      <path d="M13.73 21a2 2 0 0 1-3.46 0"/>
                    </svg>
                    <span>监控</span>
                  </div>
                  <template v-if="group.primary.exists !== false">
                    <div class="store-action-pill pill-record" @click="handleRecord(group.primary)" title="放单规律与库存历史">
                      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="13" height="13">
                        <polyline points="22 12 18 12 15 21 9 3 6 12 2 12"/>
                      </svg>
                      <span>规律</span>
                    </div>
                    <div class="store-action-pill pill-search" @click="handleOtherSearch(group.primary)" title="跨平台搜索比价">
                      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="13" height="13">
                        <circle cx="11" cy="11" r="8"/><line x1="21" y1="21" x2="16.65" y2="16.65"/>
                      </svg>
                      <span>比价</span>
                    </div>
                  </template>
                  <div class="store-ignore-btn" @click.stop="handleIgnore(group.primary)" title="屏蔽该门店">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" width="14" height="14">
                      <circle cx="12" cy="12" r="10"/><line x1="4.93" y1="4.93" x2="19.07" y2="19.07"/>
                    </svg>
                  </div>
                </div>
              </div>
            </div>
          </div>

          <!-- Activity list -->
          <div v-if="group.primary.exists === false" class="not-exist-tip">
            门店活动当前不存在
          </div>
          <div v-else class="activity-list" :class="{ 'single-activity': group.activities.length === 1 }">
            <div
              v-for="activity in group.activities"
              :key="[activity.promotionId, activity.price, activity.rebatePrice, activity.startTime, activity.endTime, activity.rebateConditionStr].join('|')"
              class="activity-row"
            >
              <div class="activity-info">
                <span v-if="activity.rebateRatio != null" class="price-tag">
                  返<em class="rebate">{{ formatRatioPercent(activity.rebateRatio) }}%</em>&nbsp;最高<em>{{ activity.rebateMax }}</em>元
                </span>
                <span v-else-if="activity.price != null && activity.rebatePrice != null" class="price-tag">
                  满<em>{{ activity.price }}</em>返<em class="rebate">{{ activity.rebatePrice }}</em>
                </span>
                <span v-else class="price-tag">
                  返<em class="rebate">{{ formatRatioPercent(activity.rebateRatio) }}%</em>
                </span>
                <div class="activity-tags">
                  <span class="info-chip">{{ (activity.startTime && activity.endTime) ? (activity.startTime + '-' + activity.endTime) : '全天有效' }}</span>
                  <span v-if="activity.rebateConditionStr" class="info-chip">{{ activity.rebateConditionStr }}</span>
                  <span
                    class="info-chip"
                    :class="{ 'chip-danger': !activity.historical && activity.leftNumber === 0, 'chip-success': !activity.historical && activity.leftNumber > 0 }"
                  >
                    <span v-if="!activity.historical && activity.leftNumber > 0" class="live-stock-dot"></span>
                    {{ stackQuotaText(activity.leftNumber, activity.historical) }}
                  </span>
                  <span v-if="activity.observedAt" class="info-chip" :title="'上次变化 ' + offerTime(activity.changedAt)">
                    {{ offerTime(activity.observedAt) }} {{ activity.historical ? '记录' : '确认' }}
                  </span>
                </div>
              </div>
            </div>
          </div>
        </div>

        <!-- 其它搜索 dialog -->
        <el-dialog
          title="其它搜索"
          v-model="otherSearchVisible"
          width="500px"
          class="other-search-dialog"
          :close-on-click-modal="true"
          :append-to-body="true"
          style="margin-top: 5vh"
        >
          <div class="other-search-content">
            <div class="other-search-input-row">
              <el-input
                v-model="otherSearchKeyword"
                placeholder="输入门店名称搜索"
                clearable
                @keyup.enter="executeOtherSearch"
              />
              <el-button
                type="primary"
                @click="executeOtherSearch"
                :loading="otherSearchLoading"
                style="flex-shrink: 0; margin-left: 10px"
              >搜索</el-button>
            </div>
            <div class="other-search-results">
              <div v-if="otherSearchLoading" class="other-search-loading">
                <el-icon class="is-loading" :size="20"><i class="el-icon-loading" /></el-icon>
                <span>搜索中...</span>
              </div>
              <div v-else-if="otherSearchResults.length === 0 && !otherSearchLoading && otherSearchDone" class="other-search-empty">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" width="32" height="32" style="opacity: 0.4; margin-bottom: 8px">
                  <circle cx="11" cy="11" r="8"/><line x1="21" y1="21" x2="16.65" y2="16.65"/>
                  <line x1="8" y1="11" x2="14" y2="11"/>
                </svg>
                <div>未找到相关门店，试试换个关键词吧</div>
              </div>
              <div v-else-if="otherSearchResults.length === 0 && !otherSearchLoading && !otherSearchDone" class="other-search-empty">
                搜索中，请稍候...
              </div>
              <div
                v-for="group in otherSearchGroupedList"
                :key="group.uniqId"
                class="store-card"
                :class="{ 'sold-out': !group.hasAvailable }"
              >
                <!-- Card header: shared store info（复用首页卡片，不展示操作按钮） -->
                <div class="card-main">
                  <div class="store-avatar">
                    <img v-if="group.primary.icon" :src="group.primary.icon" :alt="group.primary.name" />
                    <span v-else class="avatar-letter">{{ (group.primary.name || '?').charAt(0) }}</span>
                  </div>
                  <div class="store-body">
                    <div class="store-name-row">
                      <span class="store-name">{{ group.primary.name }}</span>
                    </div>
                    <div class="store-meta-row">
                      <div class="store-meta-left">
                        <span class="distance-tag">{{ group.primary.distanceStr }}</span>
                        <span :class="getPlatformClass(group.primary.type)" class="badge">{{ getPlatformName(group.primary.type) }}</span>
                        <span class="badge store-type-badge">{{ getStoreTypeName(group.primary.storeTypeEnum) }}</span>
                      </div>
                    </div>
                  </div>
                </div>

                <!-- Activity list -->
                <div class="activity-list" :class="{ 'single-activity': group.activities.length === 1 }">
                  <div
                    v-for="activity in group.activities"
                    :key="activity.promotionId"
                    class="activity-row"
                  >
                    <div class="activity-info">
                      <span v-if="activity.storeTypeEnum === 'XC_MANJIAN' || activity.storeTypeEnum === 'WM_MANJIAN' || activity.storeTypeEnum === 'XX_MANJIAN'" class="price-tag">
                        满<em>{{ activity.price }}</em>返<em class="rebate">{{ activity.rebatePrice }}</em>
                      </span>
                      <span v-else class="price-tag">
                        返<em class="rebate">{{ formatRatioPercent(activity.rebateRatio) }}%</em>&nbsp;最高<em>{{ activity.rebateMax }}</em>元
                      </span>
                      <div class="activity-tags">
                        <span class="info-chip">{{ (activity.startTime && activity.endTime) ? (activity.startTime + '-' + activity.endTime) : '全天有效' }}</span>
                        <span
                          class="info-chip"
                          :class="{ 'chip-danger': !activity.historical && activity.leftNumber === 0, 'chip-success': !activity.historical && activity.leftNumber > 0 }"
                        >
                          {{ stackQuotaText(activity.leftNumber, activity.historical) }}
                        </span>
                      </div>
                    </div>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </el-dialog>

        <!-- Notify config dialog -->
        <el-dialog
          title="门店监控配置"
          v-model="notifyConfigVisible"
          width="500px"
          class="monitor-dialog"
          :close-on-click-modal="false"
          :modal-append-to-body="true"
          :append-to-body="true"
          :before-close="handleDialogClose"
          style="margin-top: 5vh"
        >
          <div class="dialog-content">
            <div v-if="currentNotifyStore" class="store-preview">
              <div class="store-preview-icon">
                <img
                  v-if="currentNotifyStore.icon"
                  :src="currentNotifyStore.icon"
                  :alt="currentNotifyStore.name"
                />
                <span v-else>{{ currentNotifyStore.name.charAt(0) }}</span>
              </div>
              <div class="store-preview-info">
                <div class="store-preview-name">{{ currentNotifyStore.name }}</div>
              </div>
            </div>

            <el-form
              :model="notifyConfigForm"
              :rules="notifyConfigRules"
              ref="notifyConfigFormRef"
              label-width="110px"
              class="config-form"
            >
              <el-row :gutter="20">
                <el-col :span="12">
                  <el-form-item label="开始时间" prop="startHour">
                    <el-input-number
                      v-model="notifyConfigForm.startHour"
                      :min="0"
                      :max="23"
                      controls-position="right"
                      style="width: 100%"
                    />
                  </el-form-item>
                </el-col>
                <el-col :span="12">
                  <el-form-item label="结束时间" prop="endHour">
                    <el-input-number
                      v-model="notifyConfigForm.endHour"
                      :min="0"
                      :max="23"
                      controls-position="right"
                      style="width: 100%"
                    />
                  </el-form-item>
                </el-col>
              </el-row>

              <el-form-item label="运行星期" prop="weeks">
                <el-checkbox-group v-model="notifyConfigForm.weeks">
                  <el-checkbox
                    v-for="opt in weekOptions"
                    :key="opt.value"
                    :label="opt.value"
                    :value="opt.value"
                  >
                    {{ opt.label }}
                  </el-checkbox>
                </el-checkbox-group>
              </el-form-item>

              <el-form-item label="检测间隔(分)">
                <el-input-number
                  v-model="notifyConfigForm.intervalMinutes"
                  :min="1"
                  :max="120"
                  controls-position="right"
                  style="width: 140px"
                />
                <span style="margin-left: 10px; font-size: 12px; color: #86868b;">每 {{ notifyConfigForm.intervalMinutes || 5 }} 分钟检测一次</span>
              </el-form-item>

              <el-form-item prop="cron">
                <el-collapse v-model="notifyConfigCronCollapseActive" style="width: 100%">
                  <el-collapse-item title="自定义 cron 表达式（高级）" name="cron">
                    <el-input
                      v-model="notifyConfigForm.cron"
                      placeholder="如：0 15 9 * * ?（6位，含秒）"
                      clearable
                      style="width: 100%"
                    />
                    <p class="cron-tip">填写后将完全按 cron 执行，无需设置开始/结束时间和运行星期。</p>
                  </el-collapse-item>
                </el-collapse>
              </el-form-item>

              <el-form-item label="提醒频率">
                <el-radio-group v-model="notifyConfigForm.remindFrequency">
                  <el-radio label="ONCE" value="ONCE">只提醒一次</el-radio>
                  <el-radio label="DAILY" value="DAILY">每日提醒</el-radio>
                  <el-radio label="NONE" value="NONE">不提醒</el-radio>
                </el-radio-group>
              </el-form-item>
            </el-form>
          </div>

          <template #footer>
            <div class="dialog-footer">
              <el-button @click="handleDialogClose" class="cancel-btn">取消</el-button>
              <el-button
                type="primary"
                @click="handleNotifyConfigSave"
                :loading="notifyConfigSaving"
                class="confirm-btn"
              >
                {{ notifyConfigSaving ? '保存中...' : '确定配置' }}
              </el-button>
            </div>
          </template>
        </el-dialog>

        <!-- Scroll load more indicator -->
        <div class="scroll-loading-container" v-if="storeList.length > 0">
          <div v-if="currentTabIsLoadingMore" class="loading-more">
            <div class="loading-dots">
              <span></span><span></span><span></span>
            </div>
            <span>加载中</span>
          </div>

          <div v-else-if="loadError" class="load-error-container">
            <span class="load-error-text">加载失败</span>
            <button class="load-retry-btn" @click="retryLoadMore">重新加载</button>
          </div>

          <div v-else-if="!currentTabHasNextPage" class="no-more-data">
            <span class="divider-line"></span>
            <span>没有更多了</span>
            <span class="divider-line"></span>
          </div>

          <div v-else class="load-more-trigger" ref="loadMoreTrigger">
            &nbsp;
          </div>

          <div class="pagination-info">共 {{ groupedStoreList.length }} 家门店，{{ storeList.length }} 个活动</div>
        </div>
      </div>
    </template>
  </div>
</div>
</template>

<style lang="scss" scoped>
// ============================================
// Variables
// ============================================
$primary: #007aff;
$primary-light: #eaf3ff;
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
$radius-full: 999px;

// ============================================
// Page layout
// ============================================
.home-page {
  padding-bottom: 20px;
  padding-bottom: calc(20px + env(safe-area-inset-bottom));
  overflow-x: hidden;
  overflow-x: clip;
  max-width: 100%;
}

// ============================================
// Sticky Header (学习通助手 #ne-21box 同款 Liquid Glass)
// ============================================
.header {
  position: sticky;
  top: 8px;
  z-index: 100;
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.64) 0%, rgba(241, 245, 249, 0.50) 100%);
  backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  -webkit-backdrop-filter: blur(22px) saturate(185%) brightness(1.04);
  border: 1px solid rgba(255, 255, 255, 0.80);
  border-radius: 22px;
  padding: 14px 16px;
  margin-bottom: 14px;
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.08),
    0 24px 48px -12px rgba(15, 23, 42, 0.20),
    0 10px 26px -8px rgba(15, 23, 42, 0.12),
    inset 0 1px 0 rgba(255, 255, 255, 0.94),
    inset 0 -1px 0 rgba(15, 23, 42, 0.05);
  transition: box-shadow 0.3s;

  &::after {
    content: '';
    position: absolute;
    left: 20px;
    right: 20px;
    bottom: -1px;
    height: 1px;
    background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.92), transparent);
    pointer-events: none;
  }
}

// ============================================
// Tab Bar (内嵌玻璃槽 + 悬浮高光玻璃滑块)
// ============================================
.tab-bar {
  display: flex;
  background: rgba(255, 255, 255, 0.45);
  border: 1px solid rgba(255, 255, 255, 0.72);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.05),
    inset 0 1px 0 rgba(255, 255, 255, 0.78);
  border-radius: 14px;
  padding: 4px;
  margin-bottom: 10px;
  overflow-x: auto;
  scrollbar-width: none;
  &::-webkit-scrollbar {
    display: none;
  }

  .tab-item {
    flex: 1;
    min-width: fit-content;
    padding: 0 10px;
    text-align: center;
    height: 36px;
    line-height: 36px;
    font-size: 13.5px;
    font-weight: 600;
    color: rgba(15, 23, 42, 0.74);
    border-radius: 10px;
    border: 1px solid transparent;
    cursor: pointer;
    transition: all 0.2s cubic-bezier(0.22, 1, 0.36, 1);
    -webkit-tap-highlight-color: transparent;
    white-space: nowrap;

    // 移动端短文案默认隐藏（桌面只显示全称）
    .tab-label-short {
      display: none;
    }

    &:hover:not(.active) {
      background: rgba(255, 255, 255, 0.52);
      color: rgba(15, 23, 42, 0.92);
    }

    &.active {
      background: rgba(255, 255, 255, 0.84);
      border-color: rgba(255, 255, 255, 0.92);
      color: $primary;
      box-shadow:
        0 0 0 1px rgba(15, 23, 42, 0.07),
        inset 0 1px 0 rgba(255, 255, 255, 0.98),
        0 4px 10px -2px rgba(15, 23, 42, 0.16);
    }

    &:active {
      transform: scale(0.96);
    }
  }
}

// 手机：一行放不下 6 个页签（晓晓/收藏门店会被滑出屏幕外看不见），
// 改成紧凑 3×2 网格全部平铺可见，同时压缩纵向高度释放可视区
@media (max-width: 768px) {
  .tab-bar {
    display: grid;
    grid-template-columns: repeat(3, 1fr);
    gap: 3px;
    padding: 3px;
    margin-bottom: 7px;
    overflow-x: visible;

    .tab-item {
      height: 30px;
      line-height: 30px;
      font-size: 12.5px;
      padding: 0 4px;
      min-width: 0;
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;

      .tab-label-full {
        display: none;
      }

      .tab-label-short {
        display: inline;
      }
    }
  }
}

// ============================================
// Header top bar
// ============================================
.header-top {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}

.address-trigger {
  display: flex;
  align-items: center;
  gap: 5px;
  padding: 6px 12px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.68);
  border: 1px solid rgba(255, 255, 255, 0.82);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.06),
    inset 0 1px 0 rgba(255, 255, 255, 0.92),
    0 2px 6px -1px rgba(15, 23, 42, 0.08);
  color: rgba(15, 23, 42, 0.88);
  font-size: 13.5px;
  font-weight: 600;
  cursor: pointer;
  max-width: 50%;
  transition: all 0.2s;
  -webkit-tap-highlight-color: transparent;

  &:hover {
    background: rgba(255, 255, 255, 0.86);
    color: $primary;
  }

  &:active {
    transform: scale(0.96);
  }
}

// 地址旁的定位快捷按钮：与学习通 .ne21-btn-secondary 同款玻璃胶囊
.header-locate-btn {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 6px 12px;
  flex-shrink: 0;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.68);
  border: 1px solid rgba(255, 255, 255, 0.82);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.06),
    inset 0 1px 0 rgba(255, 255, 255, 0.92),
    0 2px 6px -1px rgba(15, 23, 42, 0.08);
  color: $primary;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
  transition: all 0.2s, transform 100ms ease-out;

  &:hover {
    background: rgba(255, 255, 255, 0.88);
    transform: translateY(-1px);
  }

  &:active {
    transform: scale(0.95);
  }

  .locate-svg {
    display: block;
  }

  &.locating {
    opacity: 0.65;

    .locate-svg {
      animation: xc-locate-spin 0.9s linear infinite;
    }
  }
}

@keyframes xc-locate-spin {
  50% {
    transform: rotate(180deg) scale(0.85);
  }
  100% {
    transform: rotate(360deg);
  }
}

.loc-icon {
  width: 16px;
  height: 16px;
  flex-shrink: 0;
  color: $primary;
}

.address-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  flex: 1;
  min-width: 0;
}

.arrow-icon {
  width: 14px;
  height: 14px;
  flex-shrink: 0;
  opacity: 0.6;
}

.filter-dropdown-wrapper {
  display: flex;
  align-items: center;
  margin-left: auto;

  .filter-toggle-btn {
    display: flex;
    align-items: center;
    gap: 4px;
    padding: 6px 12px;
    border-radius: 12px;
    font-size: 13px;
    font-weight: 600;
    color: rgba(15, 23, 42, 0.78);
    background: rgba(255, 255, 255, 0.62);
    border: 1px solid rgba(255, 255, 255, 0.80);
    box-shadow:
      0 0 0 1px rgba(15, 23, 42, 0.06),
      inset 0 1px 0 rgba(255, 255, 255, 0.88),
      0 1px 2px rgba(15, 23, 42, 0.06);
    cursor: pointer;
    transition: all 0.2s;
    -webkit-tap-highlight-color: transparent;

    &.filter-active-avail {
      background: rgba(236, 253, 245, 0.82);
      color: #059669;
      border: 1px solid rgba(167, 243, 208, 0.9);
    }

    &.filter-active-unavail {
      background: rgba(254, 242, 242, 0.82);
      color: #dc2626;
      border: 1px solid rgba(254, 202, 202, 0.9);
    }

    &:hover {
      background: rgba(255, 255, 255, 0.84);
    }

    .arrow-down-icon {
      opacity: 0.6;
    }
  }
}

.filter-popover-menu {
  .el-dropdown-menu__item {
    display: flex;
    align-items: center;
    gap: 8px;
    font-size: 13px;
    padding: 8px 16px;

    &.is-selected {
      color: $primary;
      font-weight: 600;
      background: rgba(0, 122, 255, 0.08);
    }

    .dot-indicator {
      width: 8px;
      height: 8px;
      border-radius: 50%;
      display: inline-block;

      &.dot-all {
        background: #9ca3af;
      }
      &.dot-green {
        background: #10b981;
      }
      &.dot-red {
        background: #ef4444;
      }
    }
  }
}

.filter-toggle {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 6px 12px;
  border-radius: 12px;
  font-size: 13px;
  color: rgba(15, 23, 42, 0.78);
  background: rgba(255, 255, 255, 0.62);
  border: 1px solid rgba(255, 255, 255, 0.80);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.06),
    inset 0 1px 0 rgba(255, 255, 255, 0.88);
  cursor: pointer;
  transition: all 0.2s;
  -webkit-tap-highlight-color: transparent;

  &.active {
    background: $primary;
    color: #fff;
  }

  &:active {
    transform: scale(0.96);
  }
}

// ============================================
// Search bar (学习通 .ne21-select 半透明玻璃输入槽)
// ============================================
.search-bar {
  display: flex;
  align-items: center;
  background: rgba(255, 255, 255, 0.58);
  border: 1px solid rgba(255, 255, 255, 0.78);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.06),
    inset 0 1px 0 rgba(255, 255, 255, 0.88),
    0 2px 6px -1px rgba(15, 23, 42, 0.06);
  border-radius: 14px;
  padding: 0 5px 0 14px;
  height: 42px;
  margin-bottom: 10px;
  transition: background 0.2s, box-shadow 0.2s;

  &:focus-within {
    background: rgba(255, 255, 255, 0.86);
    box-shadow:
      0 0 0 1px rgba(0, 122, 255, 0.35),
      0 0 0 3px rgba(0, 122, 255, 0.14),
      inset 0 1px 0 #ffffff;
  }
}

.search-icon {
  width: 18px;
  height: 18px;
  flex-shrink: 0;
  color: rgba(15, 23, 42, 0.50);
}

.search-input-native {
  flex: 1;
  border: none;
  background: transparent;
  outline: none;
  font-size: 14.5px;
  padding: 0 8px;
  color: rgba(15, 23, 42, 0.90);
  min-width: 0;

  &::placeholder {
    color: rgba(15, 23, 42, 0.45);
  }

  &::-webkit-search-cancel-button,
  &::-webkit-search-decoration {
    -webkit-appearance: none;
  }
}

.search-clear {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  color: $text-hint;
  cursor: pointer;
  flex-shrink: 0;
  -webkit-tap-highlight-color: transparent;
}

.search-btn {
  flex-shrink: 0;
  background: rgba(255, 255, 255, 0.86);
  color: rgba(15, 23, 42, 0.92);
  border: 1px solid rgba(255, 255, 255, 0.92);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.07),
    inset 0 1px 0 #ffffff,
    0 4px 10px -2px rgba(15, 23, 42, 0.16);
  font-size: 13.5px;
  font-weight: 600;
  padding: 0 16px;
  height: 32px;
  line-height: 32px;
  border-radius: 10px;
  cursor: pointer;
  transition: all 0.18s;
  -webkit-tap-highlight-color: transparent;

  &:hover {
    background: #ffffff;
    color: $primary;
    transform: translateY(-1px);
  }

  &:active {
    transform: scale(0.96);
  }
}

.search-history {
  background: rgba(255, 255, 255, 0.56);
  backdrop-filter: blur(16px);
  border: 1px solid rgba(255, 255, 255, 0.76);
  border-radius: 14px;
  padding: 10px 14px;
  margin-bottom: 10px;
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.05),
    inset 0 1px 0 rgba(255, 255, 255, 0.85);
}

.search-history-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
}

.search-history-title {
  font-size: 12px;
  color: #64748b;
}

.search-history-clear {
  font-size: 12px;
  color: #64748b;
  cursor: pointer;

  &:active {
    color: #334155;
  }
}

.search-history-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.search-history-tag {
  display: inline-block;
  background: rgba(255, 255, 255, 0.65);
  border: 1px solid rgba(255, 255, 255, 0.80);
  box-shadow: 0 0 0 1px rgba(15, 23, 42, 0.05), inset 0 1px 0 rgba(255, 255, 255, 0.9);
  color: rgba(15, 23, 42, 0.82);
  font-size: 12.5px;
  padding: 4px 12px;
  border-radius: 10px;
  cursor: pointer;
  transition: all 0.15s;
  -webkit-tap-highlight-color: transparent;

  &:hover {
    background: rgba(255, 255, 255, 0.88);
  }
}

// ============================================
// Sort chips (学习通 .ne21-btn 玻璃胶囊)
// ============================================
.sort-chips {
  display: flex;
  gap: 8px;
  overflow-x: auto;
  -webkit-overflow-scrolling: touch;
  scrollbar-width: none;
  -ms-overflow-style: none;

  &::-webkit-scrollbar {
    display: none;
  }
}

.chip {
  flex-shrink: 0;
  padding: 5px 14px;
  border-radius: 10px;
  font-size: 12.5px;
  font-weight: 500;
  color: rgba(15, 23, 42, 0.74);
  background: rgba(255, 255, 255, 0.54);
  border: 1px solid rgba(255, 255, 255, 0.76);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.05),
    inset 0 1px 0 rgba(255, 255, 255, 0.82),
    0 1px 2px rgba(15, 23, 42, 0.05);
  cursor: pointer;
  transition: all 0.2s;
  -webkit-tap-highlight-color: transparent;
  white-space: nowrap;

  &:hover:not(.active) {
    background: rgba(255, 255, 255, 0.74);
    color: rgba(15, 23, 42, 0.92);
  }

  &.active {
    background: rgba(255, 255, 255, 0.88);
    border-color: rgba(255, 255, 255, 0.95);
    color: $primary;
    font-weight: 600;
    box-shadow:
      0 0 0 1px rgba(15, 23, 42, 0.07),
      inset 0 1px 0 #ffffff,
      0 4px 10px -2px rgba(15, 23, 42, 0.16);
  }

  &:active {
    transform: scale(0.96);
  }
}

// ============================================
// Address Drawer
// ============================================
.address-drawer-mask {
  position: fixed;
  inset: 0;
  z-index: 2000;
  background: rgba(0, 0, 0, 0.45);
}

.address-drawer {
  position: absolute;
  bottom: 0;
  left: 0;
  right: 0;
  background: #fff;
  border-radius: $radius-lg $radius-lg 0 0;
  max-height: 70vh;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.drawer-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 16px;
  border-bottom: 1px solid $border;
}

.drawer-title {
  font-size: 16px;
  font-weight: 600;
  color: $text-primary;
}

.drawer-close {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border-radius: 50%;
  background: #f3f4f6;
  cursor: pointer;
  color: $text-secondary;
}

.drawer-search {
  padding: 12px 16px;
}

.drawer-list {
  flex: 1;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
  padding: 0 16px;
}

.drawer-loading,
.drawer-empty {
  text-align: center;
  padding: 30px 0;
  color: $text-hint;
  font-size: 14px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
}

.drawer-addr-item {
  position: relative;
  padding: 14px 36px 14px 0;
  border-bottom: 1px solid #f3f4f6;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;

  &:active {
    background: #f9fafb;
  }

  &.selected {
    .addr-name {
      color: $primary;
      font-weight: 600;
    }
  }
}

.addr-name {
  font-size: 15px;
  color: $text-primary;
  font-weight: 500;
  margin-bottom: 4px;
}

.addr-detail {
  font-size: 12px;
  color: $text-hint;
  line-height: 1.4;
}

.addr-check {
  position: absolute;
  right: 4px;
  top: 50%;
  transform: translateY(-50%);
  color: $primary;
}

.drawer-footer {
  display: flex;
  gap: 10px;
  padding: 12px 16px;
  padding-bottom: calc(12px + env(safe-area-inset-bottom));
  border-top: 1px solid $border;

  > div {
    flex: 1;
  }
}

// 「定位当前位置」：主操作，实底蓝；「管理地址」保持原来的浅蓝次操作样式
.drawer-locate-btn {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  color: #fff;
  font-size: 15px;
  font-weight: 500;
  padding: 10px;
  cursor: pointer;
  border-radius: $radius-md;
  background: $primary;
  transition: background 0.2s ease;

  &:hover {
    background: #0071e3;
  }

  &:active {
    transform: scale(0.96);
  }

  &.disabled {
    opacity: 0.6;
    cursor: default;
  }
}

.drawer-add-btn {
  text-align: center;
  color: $primary;
  font-size: 15px;
  font-weight: 500;
  padding: 10px;
  cursor: pointer;
  border-radius: $radius-md;
  background: $primary-light;

  &:active {
    background: #e2e6f9;
  }
}

// Drawer transitions
.drawer-fade-enter-active,
.drawer-fade-leave-active {
  transition: opacity 0.3s ease;
}
.drawer-fade-enter-from,
.drawer-fade-leave-to {
  opacity: 0;
}

.drawer-slide-enter-active {
  transition: transform 0.3s cubic-bezier(0.32, 0.72, 0, 1);
}
.drawer-slide-leave-active {
  transition: transform 0.25s cubic-bezier(0.32, 0.72, 0, 1);
}
.drawer-slide-enter-from,
.drawer-slide-leave-to {
  transform: translateY(100%);
}

// ============================================
// Content area
// ============================================
.content {
  min-height: 50vh;
  overflow-x: hidden;
  max-width: 100%;
}

// ============================================
// Loading skeleton
// ============================================
.loading-container {
  display: grid;
  grid-template-columns: 1fr;
  gap: 12px;
}

.loading-skeleton {
  display: flex;
  gap: 12px;
  padding: 16px;
  background: $card-bg;
  border-radius: $radius-md;
}

.skeleton-avatar {
  width: 64px;
  height: 64px;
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
  padding: 60px 20px;
}

.empty-illustration {
  margin-bottom: 16px;
}

.empty-title {
  font-size: 16px;
  font-weight: 600;
  color: $text-primary;
  margin-bottom: 6px;
}

.empty-desc {
  font-size: 14px;
  color: $text-hint;
}

// ============================================
// Store card
// ============================================
.store-list {
  display: grid;
  grid-template-columns: 1fr;
  gap: 12px;
}

.store-card {
  background: linear-gradient(165deg, rgba(255, 255, 255, 0.80) 0%, rgba(248, 250, 252, 0.66) 52%, rgba(241, 245, 249, 0.74) 100%);
  border: 1px solid rgba(255, 255, 255, 0.86);
  border-radius: 22px;
  padding: 16px;
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.07),
    0 16px 32px -12px rgba(15, 23, 42, 0.14),
    0 6px 18px -6px rgba(15, 23, 42, 0.08),
    inset 0 1px 0 rgba(255, 255, 255, 0.96),
    inset 0 -1px 0 rgba(15, 23, 42, 0.04);
  transition: transform 180ms cubic-bezier(0.22, 1, 0.36, 1), box-shadow 0.2s ease, background 0.2s ease;
  overflow: hidden;
  max-width: 100%;

  @media (hover: hover) {
    &:hover {
      transform: translateY(-2px);
      background: linear-gradient(165deg, rgba(255, 255, 255, 0.88) 0%, rgba(248, 250, 252, 0.74) 100%);
      box-shadow:
        0 0 0 1px rgba(0, 122, 255, 0.18),
        0 20px 40px -12px rgba(15, 23, 42, 0.18),
        0 8px 22px -8px rgba(15, 23, 42, 0.10),
        inset 0 1px 0 rgba(255, 255, 255, 0.98),
        inset 0 -1px 0 rgba(15, 23, 42, 0.04);
    }
  }

  &.sold-out {
    background: linear-gradient(180deg, rgba(255, 255, 255, 0.54) 0%, rgba(241, 245, 249, 0.44) 100%);
    .card-main {
      opacity: 0.62;
    }
    .card-tags .info-chip:not(.chip-danger) {
      opacity: 0.62;
    }
  }
}

@keyframes card-rise {
  from {
    opacity: 0;
    transform: translateY(10px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

.card-main {
  display: flex;
  gap: 12px;
  align-items: flex-start;
}

.store-actions {
  display: flex;
  flex-direction: column;
  gap: 6px;
  flex-shrink: 0;
}

.favorite-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.58);
  border: 1px solid rgba(255, 255, 255, 0.78);
  box-shadow: 0 0 0 1px rgba(15, 23, 42, 0.05), inset 0 1px 0 rgba(255, 255, 255, 0.85);
  color: #94a3b8;
  cursor: pointer;
  transition: all 0.2s;
  -webkit-tap-highlight-color: transparent;
  margin-top: 1px;
  flex-shrink: 0;

  &:hover {
    background: rgba(254, 243, 199, 0.85);
    color: #f59e0b;
  }

  &:active {
    transform: scale(0.92);
  }

  &.active {
    background: rgba(254, 243, 199, 0.9);
    border-color: rgba(253, 230, 138, 0.9);
    color: #f59e0b;
  }
}

.store-action-pill {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  height: 26px;
  padding: 0 10px;
  border-radius: 10px;
  font-size: 11.5px;
  font-weight: 600;
  background: rgba(255, 255, 255, 0.68);
  color: rgba(15, 23, 42, 0.84);
  border: 1px solid rgba(255, 255, 255, 0.82);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.06),
    inset 0 1px 0 rgba(255, 255, 255, 0.92),
    0 2px 6px -1px rgba(15, 23, 42, 0.08);
  cursor: pointer;
  flex-shrink: 0;
  user-select: none;
  transition: transform 120ms ease-out, background 0.18s, color 0.18s, box-shadow 0.18s;
  -webkit-tap-highlight-color: transparent;

  &.pill-notify:hover {
    background: rgba(254, 243, 199, 0.9);
    color: #b45309;
    transform: translateY(-1px);
  }

  &.pill-record:hover {
    background: rgba(224, 231, 255, 0.9);
    color: #4338ca;
    transform: translateY(-1px);
  }

  &.pill-search:hover {
    background: rgba(234, 243, 255, 0.92);
    color: #0066cc;
    transform: translateY(-1px);
  }

  &:active {
    transform: scale(0.94);
  }
}

.store-ignore-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.56);
  border: 1px solid rgba(255, 255, 255, 0.76);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.05),
    inset 0 1px 0 rgba(255, 255, 255, 0.85);
  color: #64748b;
  cursor: pointer;
  flex-shrink: 0;
  transition: all 0.2s;
  -webkit-tap-highlight-color: transparent;

  &:hover {
    background: rgba(254, 226, 226, 0.9);
    color: #dc2626;
  }

  &:active {
    transform: scale(0.92);
  }
}

.store-avatar {
  width: 60px;
  height: 60px;
  border-radius: 14px;
  background: linear-gradient(180deg, #007aff 0%, #0066e8 100%);
  box-shadow:
    0 0 0 1px rgba(255, 255, 255, 0.85),
    0 4px 12px -2px rgba(15, 23, 42, 0.16);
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

.store-meta-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}

.meta-sep {
  color: $text-hint;
  opacity: 0.5;
}

.open-hours-tag {
  font-size: 12px;
  color: $text-hint;
}

.store-name-row {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin-bottom: 6px;
}

.store-name {
  font-size: 15px;
  font-weight: 700;
  color: rgba(15, 23, 42, 0.92);
  flex: 1;
  min-width: 0;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
  word-break: break-all;
  line-height: 1.35;
}

.copy-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  margin-top: 2px;
  border-radius: 6px;
  color: #64748b;
  cursor: pointer;
  flex-shrink: 0;
  transition: all 0.2s;
  -webkit-tap-highlight-color: transparent;

  &:hover {
    color: $primary;
    background: rgba(255, 255, 255, 0.72);
  }

  &:active {
    transform: scale(0.9);
  }
}

.badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 7px;
  border-radius: 8px;
  font-size: 11px;
  font-weight: 600;
  flex-shrink: 0;
  border: 1px solid rgba(255, 255, 255, 0.72);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.8);
}

.store-type-badge {
  background: rgba(220, 252, 231, 0.75);
  color: #15803d;
}

.not-exist-badge {
  background: rgba(254, 226, 226, 0.8);
  color: #991b1b;
}

.badge-new {
  background: linear-gradient(135deg, #ff6b6b, #ff8e53);
  color: #fff;
}

.platform-tag {
  &.platform-meituan {
    background: rgba(254, 243, 199, 0.82);
    color: #92400e;
  }
  &.platform-eleme {
    background: rgba(219, 234, 254, 0.82);
    color: #1e40af;
  }
  &.platform-jd {
    background: rgba(254, 226, 226, 0.82);
    color: #991b1b;
  }
  &.platform-taobao {
    background: rgba(255, 237, 213, 0.85);
    color: #c2410c;
  }
  &.platform-shangou {
    background: rgba(254, 249, 195, 0.85);
    color: #854d0e;
  }
}

.price-tag {
  font-size: 13px;
  color: rgba(15, 23, 42, 0.75);

  em {
    font-style: normal;
    font-weight: 700;
    color: rgba(15, 23, 42, 0.92);
  }

  .rebate {
    color: #e11d48;
    font-size: 18px;
    font-weight: 700;
  }
}

.distance-tag {
  font-size: 12px;
  color: rgba(15, 23, 42, 0.56);
  font-weight: 500;
  flex-shrink: 0;
}

// ============================================
// Activity list (学习通 #moreSettings 同款内嵌玻璃框)
// ============================================
.activity-list {
  margin-top: 12px;
  padding: 8px 12px;
  background: rgba(255, 255, 255, 0.48);
  border: 1px solid rgba(255, 255, 255, 0.74);
  border-radius: 14px;
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.05),
    inset 0 1px 0 rgba(255, 255, 255, 0.82);

  &.single-activity {
    .activity-row {
      padding: 2px 0;
    }
  }
}

.not-exist-tip {
  margin-top: 10px;
  padding: 12px 0;
  border-top: 1px dashed rgba(15, 23, 42, 0.1);
  font-size: 13px;
  color: #64748b;
  text-align: center;
}

.activity-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 7px 0;
  border-bottom: 1px dashed rgba(15, 23, 42, 0.09);

  &:last-of-type {
    border-bottom: none;
    padding-bottom: 0;
  }
}

.activity-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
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

.activity-action {
  flex-shrink: 0;
}

.info-chip {
  font-size: 11.5px;
  padding: 3px 9px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.62);
  border: 1px solid rgba(255, 255, 255, 0.78);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.04),
    inset 0 1px 0 rgba(255, 255, 255, 0.88);
  color: rgba(15, 23, 42, 0.74);
  white-space: nowrap;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;

  &.chip-success {
    display: inline-flex;
    align-items: center;
    gap: 5px;
    background: rgba(220, 252, 231, 0.80);
    border-color: rgba(187, 247, 208, 0.9);
    color: #166534;
    font-weight: 600;
  }

  &.chip-danger {
    background: rgba(254, 226, 226, 0.78);
    border-color: rgba(254, 202, 202, 0.9);
    color: #991b1b;
    font-weight: 500;
  }
}

.live-stock-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #10b981;
  box-shadow: 0 0 0 3px rgba(16, 185, 129, 0.22);
  flex-shrink: 0;
}

.other-search-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 6px 14px;
  border-radius: $radius-full;
  background: #f3f4f6;
  color: $text-secondary;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: all 0.2s;
  -webkit-tap-highlight-color: transparent;

  &:hover {
    background: $primary-light;
    color: $primary;
  }

  &:active {
    transform: scale(0.96);
  }
}

// 其它搜索 dialog
.other-search-content {
  .other-search-input-row {
    display: flex;
    align-items: center;
    margin-bottom: 16px;
  }

  .other-search-results {
    max-height: 55vh;
    overflow-y: auto;
    display: flex;
    flex-direction: column;
    gap: 12px;

    // 复用首页门店卡片，弹窗内加边框区分背景
    .store-card {
      border: 1px solid #f0f2f5;
      box-shadow: none;
      // 防止 flex 布局压缩卡片高度导致 activity-list 被裁剪
      flex-shrink: 0;
    }
  }

  .other-search-loading {
    display: flex;
    flex-direction: row;
    align-items: center;
    justify-content: center;
    gap: 8px;
    padding: 36px 0;
    color: $text-hint;
    font-size: 14px;
  }

  .other-search-empty {
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 4px;
    padding: 36px 0;
    color: $text-hint;
    font-size: 14px;
  }
}

.store-notify-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: #f3f4f6;
  color: #6b7280;
  cursor: pointer;
  flex-shrink: 0;
  transition: all 0.2s;
  -webkit-tap-highlight-color: transparent;

  &:hover {
    background: #fef3c7;
    color: #d97706;
  }

  &:active {
    transform: scale(0.96);
  }
}

.notify-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 6px 14px;
  border-radius: $radius-full;
  background: $primary;
  color: #fff;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: background 0.2s;
  -webkit-tap-highlight-color: transparent;

  &:active {
    background: #3d5bd4;
  }
}

// ============================================
// Monitor dialog (styles in non-scoped block below due to append-to-body)
// ============================================

.store-preview {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px;
  background: linear-gradient(135deg, #f8f9fa 0%, #e9ecef 100%);
  border-radius: 6px;
  margin-bottom: 12px;
  border: 1px solid #e3e6ea;

  &-icon {
    width: 40px;
    height: 40px;
    border-radius: 6px;
    background: linear-gradient(180deg, #007aff, #0066e8);
    display: flex;
    align-items: center;
    justify-content: center;
    color: #fff;
    font-size: 14px;
    font-weight: bold;
    flex-shrink: 0;

    img {
      width: 100%;
      height: 100%;
      border-radius: 6px;
      object-fit: cover;
    }
  }

  &-info {
    flex: 1;
  }

  &-name {
    font-size: 15px;
    font-weight: 600;
    color: #2c3e50;
    margin-bottom: 3px;
  }

  &-detail {
    font-size: 13px;
    color: #666;
  }
}



// ============================================
// Dialog footer
// ============================================
.dialog-footer {
  display: flex;
  justify-content: center;
  gap: 12px;
}

.cancel-btn {
  padding: 8px 16px;
  border-radius: 6px;
  font-weight: 500;
}

.confirm-btn {
  padding: 8px 16px;
  border-radius: 6px;
  font-weight: 600;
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

.load-error-container {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 8px 0;
}

.load-error-text {
  color: $danger;
  font-size: 13px;
}

.load-retry-btn {
  padding: 4px 16px;
  font-size: 13px;
  color: $primary;
  background: $primary-light;
  border: 1px solid $primary;
  border-radius: 16px;
  cursor: pointer;
  transition: all 0.2s;

  &:hover {
    background: $primary;
    color: #fff;
  }

  &:active {
    opacity: 0.8;
  }
}

.load-more-trigger {
  min-height: 1px;
  width: 100%;
}

.pagination-info {
  color: $text-hint;
  font-size: 12px;
}

.cron-tip {
  font-size: 12px;
  color: #999;
  margin-top: 8px;
  line-height: 1.5;
}

// ============================================
// Responsive: larger screens
// ============================================
@media screen and (min-width: 769px) {
  .header {
    border-radius: $radius-lg;
    margin: 0 0 16px;
    padding: 16px 20px;
  }

  .search-bar {
    max-width: 500px;
  }

  .store-list {
    grid-template-columns: repeat(2, 1fr);
    gap: 16px;
  }

  .loading-container {
    grid-template-columns: repeat(2, 1fr);
  }

  .store-card {
    padding: 18px;
  }

  .address-drawer {
    max-width: 420px;
    left: 50%;
    transform: translateX(-50%);
    border-radius: $radius-lg $radius-lg 0 0;
  }

  .drawer-slide-enter-from,
  .drawer-slide-leave-to {
    transform: translateX(-50%) translateY(100%);
  }
}

@media screen and (min-width: 1200px) {
  .store-list {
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
  .header {
    margin-bottom: 8px;
    padding: 8px 10px;
  }

  .header-top {
    margin-bottom: 6px;
  }

  .search-bar {
    height: 36px;
    margin-bottom: 6px;
  }

  .search-btn {
    height: 28px;
    line-height: 28px;
    padding: 0 12px;
    font-size: 13px;
  }

  .chip {
    padding: 4px 11px;
    font-size: 12px;
  }

  .config-form {
    :deep(.el-form-item__label) {
      font-size: 13px;
    }
  }
}
</style>

<style lang="scss">
// Non-scoped styles for el-dialog
// append-to-body teleports dialog outside component DOM, breaking scoped styles
.other-search-dialog.el-dialog {
  max-width: calc(100vw - 32px);
  box-sizing: border-box;

  @media screen and (max-width: 768px) {
    width: 92% !important;
    margin: 16px auto !important;

    .el-dialog__body {
      padding: 16px 12px;
      max-height: 65vh;
      overflow-y: auto;
    }
  }
}

.monitor-dialog.el-dialog {
  max-width: calc(100vw - 32px);
  box-sizing: border-box;

  @media screen and (max-width: 768px) {
    width: 92% !important;
    margin: 16px auto !important;

    .el-dialog__body {
      padding: 16px 12px;
      max-height: 65vh;
      overflow-y: auto;
    }

    .el-form {
      .el-form-item__label {
        font-size: 14px;
      }

      .el-form-item {
        margin-bottom: 20px;
      }

      .el-input-number {
        .el-input__inner {
          font-size: 15px;
        }
      }

      .el-checkbox-group {
        display: flex;
        flex-wrap: wrap;
        gap: 8px 4px;

        .el-checkbox {
          margin-right: 0;
          padding: 6px 10px;
          border: 1px solid #dcdfe6;
          border-radius: 6px;

          &.is-checked {
            border-color: #007aff;
            background-color: #e6f2ff;
          }
        }
      }

      .el-row {
        .el-col {
          max-width: 100%;
          flex: 0 0 100%;

          &:first-child {
            margin-bottom: 4px;
          }
        }
      }
    }
  }
}

// ============================================
// 0元免单 / 叠加套利卡片样式
// ============================================
.tab-special {
  color: #ef4444 !important;
  font-weight: 700;
  position: relative;

  &.active {
    background: #fee2e2 !important;
    color: #dc2626 !important;
  }
}

.pool-status-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin: 0 0 10px;
  font-size: 12px;
  color: #6e6e73;
}

.pool-status-label {
  font-weight: 600;
  color: #1d1d1f;
}

.pool-chip {
  display: inline-block;
  padding: 2px 10px;
  border-radius: 999px;
  background: #eaf3ff;
  color: #0066cc;
  font-weight: 500;
}

.pool-chip-warn {
  background: #fef3c7;
  color: #b45309;
}

/* 小蚕数据来源提示条：上游受限时展示兜底说明 */
.xc-source-banner {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0 0 10px;
  padding: 7px 12px;
  border-radius: 10px;
  background: rgba(245, 158, 11, 0.12);
  color: #b45309;
  font-size: 12px;
  line-height: 1.4;

  svg {
    flex-shrink: 0;
  }
}

/* 收藏护航说明条：蓝色系与主题呼应 */
.xc-source-banner.banner-guard {
  background: rgba(0, 122, 255, 0.08);
  color: #0066cc;
}

.pool-refresh {
  font: inherit;
  border: 0;
  background: transparent;
  color: #363638;
  text-decoration: underline;
  text-underline-offset: 3px;
  cursor: pointer;
}

.stack-empty {
  overflow-wrap: anywhere;
  .empty-desc { color: #55565a; }

  .load-retry-btn {
    margin-top: 12px;
    padding: 9px 16px;
    border-radius: 10px;
    color: white;
    background: #202021;
    border-color: #202021;

    &:hover { background: #3b3b3c; }
  }
}

.stack-quick-filter {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 12px;

  .filter-chip {
    min-height: 34px;
    padding: 6px 13px;
    border-radius: 10px;
    background: rgba(255, 255, 255, 0.75);
    border: 1px solid rgba(15, 23, 42, 0.12);
    color: #39393c;
    font-size: 13px;
    font-weight: 500;
    cursor: pointer;
    white-space: nowrap;

    &:hover { border-color: #888; }

    &[aria-pressed='true'] {
      background: #202021;
      color: white;
      border-color: #202021;
    }
  }

  .chip-free { margin-left: 6px; }

  @media (max-width: 440px) {
    .filter-chip { flex-grow: 1; padding-inline: 7px; }
    .chip-free { margin-left: 0; }
  }
}

.stack-rebate-list {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 14px;

  @media screen and (min-width: 960px) {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 16px;
  }
}

.stack-card {
  min-width: 0;
  background: linear-gradient(165deg, rgba(255, 255, 255, 0.80) 0%, rgba(248, 250, 252, 0.66) 52%, rgba(241, 245, 249, 0.74) 100%);
  border-radius: 22px;
  padding: 16px;
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.07),
    0 16px 32px -12px rgba(15, 23, 42, 0.14),
    0 6px 18px -6px rgba(15, 23, 42, 0.08),
    inset 0 1px 0 rgba(255, 255, 255, 0.96),
    inset 0 -1px 0 rgba(15, 23, 42, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.86);
  transition: transform 0.2s cubic-bezier(0.22, 1, 0.36, 1), box-shadow 0.2s ease, background 0.2s ease;

  @media (hover: hover) {
    &:hover {
      transform: translateY(-2px);
      background: linear-gradient(165deg, rgba(255, 255, 255, 0.88) 0%, rgba(248, 250, 252, 0.74) 100%);
      box-shadow:
        0 0 0 1px rgba(0, 122, 255, 0.16),
        0 20px 40px -12px rgba(15, 23, 42, 0.18),
        inset 0 1px 0 #ffffff;
    }
  }

  &.card-freemeal {
    border: 1px solid rgba(254, 205, 211, 0.92);
    background: linear-gradient(165deg, rgba(255, 241, 242, 0.82) 0%, rgba(255, 255, 255, 0.68) 100%);
    box-shadow:
      0 0 0 1px rgba(244, 63, 94, 0.14),
      0 16px 32px -12px rgba(244, 63, 94, 0.15),
      inset 0 1px 0 rgba(255, 255, 255, 0.96);
  }

  &.card-soldout {
    opacity: 0.82;
    background: linear-gradient(180deg, rgba(255, 255, 255, 0.56) 0%, rgba(241, 245, 249, 0.44) 100%);
    border: 1px solid rgba(255, 255, 255, 0.74);
  }

  .stack-header {
    display: flex;
    justify-content: space-between;
    align-items: flex-start;
    gap: 10px;
    margin-bottom: 12px;

    .store-info-left {
      display: flex;
      align-items: center;
      gap: 10px;
      flex: 1;
      min-width: 0;

      > div { min-width: 0; }

      .store-mini-avatar {
        width: 40px;
        height: 40px;
        border-radius: 10px;
        object-fit: cover;
        flex-shrink: 0;
        box-shadow: 0 0 0 1px rgba(255, 255, 255, 0.85), 0 3px 8px rgba(15, 23, 42, 0.12);
      }

      .store-title-row {
        display: flex;
        align-items: center;
        gap: 6px;
        flex-wrap: wrap;
        min-width: 0;
        margin-top: 2px;

        .platform-tag-mt {
          background: #ffc300;
          color: #222;
          font-size: 10px;
          font-weight: 700;
          padding: 1px 5px;
          border-radius: 4px;
          white-space: nowrap;
        }

        .copy-btn {
          display: inline-flex;
          align-items: center;
          justify-content: center;
          background: transparent;
          border: 0;
          padding: 4px;
          color: #55565a;
          cursor: pointer;
        }
      }

      .store-title {
        font-size: 15px;
        font-weight: 700;
        color: rgba(15, 23, 42, 0.92);
        overflow-wrap: anywhere;
      }

      .distance-text {
        font-size: 12px;
        color: rgba(15, 23, 42, 0.56);
      }
    }

    .stack-badge {
      font-size: 12.5px;
      font-weight: 700;
      padding: 4px 10px;
      border-radius: 12px;
      white-space: normal;
      text-align: center;
      max-width: 62%;
      flex-shrink: 0;
      line-height: 1.35;
      box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.85), 0 2px 6px rgba(15, 23, 42, 0.08);

      &.badge-free {
        background: rgba(254, 226, 226, 0.85);
        color: #dc2626;
        border: 1px solid rgba(252, 165, 165, 0.9);
      }

      &.badge-cheap {
        background: rgba(236, 253, 245, 0.85);
        color: #059669;
        border: 1px solid rgba(167, 243, 208, 0.9);
      }
    }
  }

  .stack-calc-box {
    background: rgba(255, 255, 255, 0.50);
    border: 1px solid rgba(255, 255, 255, 0.76);
    box-shadow:
      0 0 0 1px rgba(15, 23, 42, 0.05),
      inset 0 1px 0 rgba(255, 255, 255, 0.82);
    border-radius: 14px;
    padding: 11px 12px;
    margin-bottom: 10px;

    .best-combo-tip {
      margin: 8px 0 0;
      font-size: 11px;
      color: rgba(15, 23, 42, 0.68);
      text-align: center;
      line-height: 1.4;
    }

    .calc-row {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto minmax(0, 1.2fr) auto minmax(0, 1fr);
      align-items: center;
      justify-content: space-between;
      gap: 4px;

      .calc-part {
        display: flex;
        flex-direction: column;
        align-items: center;
        gap: 2px;
        min-width: 0;
        text-align: center;
        overflow-wrap: anywhere;

        .part-label {
          font-size: 12px;
          color: rgba(15, 23, 42, 0.65);

          .best-tag {
            display: inline-block;
            margin-left: 4px;
            padding: 0 5px;
            font-size: 9px;
            font-weight: 600;
            color: #047857;
            background: rgba(209, 250, 229, 0.85);
            border: 1px solid #6ee7b7;
            border-radius: 4px;
            vertical-align: middle;
          }
        }

        .part-val {
          font-size: 12px;
          color: rgba(15, 23, 42, 0.90);
          font-weight: 600;
        }

        .part-time {
          font-size: 11px;
          color: #0066cc;
          background: rgba(255, 255, 255, 0.68);
          border: 1px solid rgba(255, 255, 255, 0.82);
          padding: 1px 6px;
          border-radius: 6px;
          margin-top: 1px;
          font-weight: 500;
          white-space: nowrap;
        }

        .part-sub, .part-condition {
          font-size: 11px;
          color: rgba(15, 23, 42, 0.68);

          &.text-danger {
            color: #dc2626 !important;
            font-weight: 600;
          }

          &.text-success {
            color: #059669 !important;
            font-weight: 600;
          }
        }

        &.result {
          .part-val {
            font-size: 14px;
            font-weight: 700;

            &.val-free {
              color: #dc2626;
            }

            &.val-cheap {
              color: #059669;
            }
          }
        }
      }

      .calc-plus, .calc-equal {
        font-size: 14px;
        font-weight: 700;
        color: rgba(15, 23, 42, 0.42);
      }

      .text-green {
        color: #059669;
      }

      @media (max-width: 480px) {
        grid-template-columns: minmax(0, 1fr) auto minmax(0, 1.2fr);
        row-gap: 8px;

        .calc-equal { display: none; }
        .calc-part.result {
          grid-column: 1 / -1;
          flex-direction: row;
          flex-wrap: wrap;
          justify-content: center;
          column-gap: 8px;
          padding-top: 8px;
          border-top: 1px solid rgba(15, 23, 42, .09);
        }
      }
    }
  }

  .stack-time-bar {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 6px;
    background: rgba(255, 255, 255, 0.46);
    border: 1px solid rgba(255, 255, 255, 0.72);
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.78);
    border-radius: 10px;
    padding: 6px 12px;
    margin-bottom: 12px;
    font-size: 12px;

    .time-bar-title {
      color: rgba(15, 23, 42, 0.65);
      font-weight: 500;
    }

    .time-bar-val {
      color: rgba(15, 23, 42, 0.90);
      font-weight: 700;
      letter-spacing: 0.5px;
    }

    .tag-status-in {
      background: rgba(220, 252, 231, 0.85);
      color: #16a34a;
      font-size: 10px;
      font-weight: 700;
      padding: 2px 7px;
      border-radius: 6px;
      margin-left: auto;
    }

  }

  .stack-footer {
    display: flex;
    justify-content: flex-end;
    align-items: center;
    flex-wrap: wrap;
    gap: 8px;


    .stack-actions {
      display: flex;
      gap: 8px;
      flex-shrink: 0;

      .schedule-btn {
        background: rgba(255, 255, 255, 0.72);
        border: 1px solid rgba(255, 255, 255, 0.86);
        box-shadow:
          0 0 0 1px rgba(15, 23, 42, 0.06),
          inset 0 1px 0 rgba(255, 255, 255, 0.95),
          0 3px 8px -2px rgba(15, 23, 42, 0.12);
        color: #4338ca;
        padding: 5px 11px;
        border-radius: 10px;
        font-size: 12px;
        font-weight: 600;
        cursor: pointer;
        white-space: nowrap;
        transition: all 0.18s;

        &:hover {
          background: rgba(255, 255, 255, 0.92);
          transform: translateY(-1px);
        }
      }

      .fav-btn {
        background: rgba(255, 255, 255, 0.62);
        border: 1px solid rgba(255, 255, 255, 0.80);
        box-shadow:
          0 0 0 1px rgba(15, 23, 42, 0.05),
          inset 0 1px 0 rgba(255, 255, 255, 0.88);
        color: rgba(15, 23, 42, 0.82);
        padding: 5px 11px;
        border-radius: 10px;
        font-size: 12px;
        font-weight: 500;
        cursor: pointer;
        transition: all 0.2s;
        white-space: nowrap;

        &:hover {
          background: rgba(255, 255, 255, 0.86);
        }

        &.is-favorited {
          background: rgba(254, 243, 199, 0.88);
          color: #d97706;
          font-weight: 600;
          border: 1px solid rgba(253, 230, 138, 0.95);
        }
      }
    }
  }
}

// ============================================
// 双平台比价卡片样式 (Liquid Glass)
// ============================================
.compare-list {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.compare-card {
  background: linear-gradient(165deg, rgba(255, 255, 255, 0.80) 0%, rgba(248, 250, 252, 0.66) 52%, rgba(241, 245, 249, 0.74) 100%);
  border-radius: 22px;
  padding: 16px;
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.07),
    0 16px 32px -12px rgba(15, 23, 42, 0.14),
    0 6px 18px -6px rgba(15, 23, 42, 0.08),
    inset 0 1px 0 rgba(255, 255, 255, 0.96);
  border: 1px solid rgba(255, 255, 255, 0.86);

  .compare-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: 8px;

    .compare-store-name {
      display: flex;
      align-items: center;
      gap: 8px;

      .name-text {
        font-size: 15px;
        font-weight: 700;
        color: rgba(15, 23, 42, 0.92);
      }

      .conf-badge {
        font-size: 11px;
        background: rgba(255, 255, 255, 0.62);
        border: 1px solid rgba(255, 255, 255, 0.8);
        color: #64748b;
        padding: 2px 6px;
        border-radius: 6px;
      }
    }

    .recommend-tag {
      font-size: 12px;

      .rec-lbl {
        color: #64748b;
      }

      .rec-val {
        color: #0066cc;
      }
    }
  }

  .recommend-reason-bar {
    font-size: 12px;
    color: rgba(15, 23, 42, 0.78);
    background: rgba(255, 255, 255, 0.56);
    border-left: 3px solid #007aff;
    padding: 6px 10px;
    border-radius: 0 8px 8px 0;
    margin-bottom: 12px;
  }

  .compare-columns {
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 10px;
    margin-bottom: 12px;

    .compare-col {
      background: rgba(255, 255, 255, 0.48);
      border: 1px solid rgba(255, 255, 255, 0.74);
      border-radius: 12px;
      padding: 10px;

      .col-title {
        font-size: 12px;
        font-weight: 700;
        color: #334155;
        margin-bottom: 6px;
        padding-bottom: 4px;
        border-bottom: 1px dashed rgba(15, 23, 42, 0.1);
      }

      .act-item {
        margin-bottom: 6px;

        .act-rule {
          font-size: 12px;
          color: #111827;

          strong {
            color: #ef4444;
          }
        }

        .act-sub {
          font-size: 11px;
          color: #64748b;
        }
      }
    }
  }

  .compare-actions {
    display: flex;
    justify-content: flex-end;

    .schedule-btn {
      background: rgba(255, 255, 255, 0.74);
      border: 1px solid rgba(255, 255, 255, 0.85);
      box-shadow: 0 0 0 1px rgba(15, 23, 42, 0.06), inset 0 1px 0 #fff;
      color: #4338ca;
      padding: 5px 12px;
      border-radius: 10px;
      font-size: 12px;
      font-weight: 600;
      cursor: pointer;
    }
  }
}

.ratio-compare-section {
  margin-top: 10px;
  background: rgba(255, 255, 255, 0.45);
  border: 1px solid rgba(255, 255, 255, 0.72);
  border-radius: 10px;
  overflow: hidden;
  transition: all 0.2s ease;

  .compare-toggle-bar {
    width: 100%;
    border: 0;
    display: flex;
    align-items: center;
    padding: 8px 12px;
    cursor: pointer;
    font-size: 12px;
    user-select: none;
    background: rgba(255, 255, 255, 0.52);

    &:hover {
      background: rgba(255, 255, 255, 0.72);
    }

    .toggle-icon {
      margin-right: 6px;
    }

    .toggle-title {
      font-weight: 600;
      color: #334155;
      flex: 1;
    }

    .toggle-arrow {
      font-size: 11px;
      color: #64748b;
    }
  }

  .compare-candidate-list {
    padding: 8px 10px;
    display: flex;
    flex-direction: column;
    gap: 6px;

    .compare-candidate-item {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto;
      align-items: center;
      gap: 8px;
      padding: 8px 10px;
      border-radius: 8px;
      background: #fff;
      font-size: 12px;
      line-height: 1.5;
      text-align: left;
      color: #656569;
      border: 1px solid #dedee2;
      cursor: pointer;

      &:hover { border-color: #888; }
      &[aria-pressed='true'] {
        border-color: #252526;
        background: #f5f5f6;
      }

      strong { color: #202021; font-weight: 600; }

      .cand-terms,
      .cand-cost-col {
        display: flex;
        flex-direction: column;
        overflow-wrap: anywhere;
      }

      .cand-cost-col {
        text-align: right;
        font-variant-numeric: tabular-nums;
      }

      @media (max-width: 420px) {
        grid-template-columns: minmax(0, 1fr);
        gap: 3px;
        .cand-cost-col {
          flex-direction: row;
          justify-content: space-between;
          gap: 4px;
        }
      }
    }
  }
}
</style>
