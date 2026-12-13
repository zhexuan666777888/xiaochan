import assert from 'node:assert/strict'
import test from 'node:test'
import { deferred, homeHarness, storeResponse } from './helpers.mjs'

function stackResponse(items) {
  return { data: { success: true, data: items } }
}

test('stack search opens with its own keyword and availability, independent from the full-rebate tab', async () => {
  const { state, posts } = homeHarness()
  state.searchForm.name = '另一家店'
  state.searchForm.availabilityFilter = 'UNAVAILABLE'
  const first = state.handleTabChange('stackRebate')
  assert.equal(posts[0].data.keyword, '')
  assert.equal(posts[0].data.availabilityFilter, 'ALL')
  assert.equal(posts[0].data.onlyFreeMeal, false)
  posts[0].resolve(stackResponse([]))
  await first
  state.currentSearchName.value = '蔓味轻食'
  const second = state.setAvailabilityFilter('AVAILABLE')
  assert.equal(posts[1].data.keyword, '蔓味轻食')
  assert.equal(posts[1].data.onlyAvailable, true)
  posts[1].resolve(stackResponse([]))
  await second
  const third = state.handleTabChange('xiaochan')
  assert.equal(posts[2].data.name, '另一家店')
  assert.equal(posts[2].data.availabilityFilter, 'UNAVAILABLE')
  posts[2].resolve(storeResponse('xiaochan', '另一家店'))
  await third
})

test('0 yuan can combine with availability and toggle off without losing the stock filter', async () => {
  const { state, posts } = homeHarness()
  state.activeTab.value = 'stackRebate'
  const first = state.handleAddressChange('2')
  posts[0].resolve(stackResponse([{ netCost: 8.44, isFreeMeal: false }]))
  await first
  const free = state.toggleOnlyFreeMeal()
  assert.equal(posts[1].data.onlyFreeMeal, true)
  assert.equal(posts[1].data.locationId, 2)
  assert.equal(state.stackRebateList.value.length, 0)
  posts[1].resolve(stackResponse([{ netCost: 0, isFreeMeal: true, bothAvailable: false }]))
  await free
  assert.equal(state.displayedStackRebateList.value.length, 1)
  const available = state.setAvailabilityFilter('AVAILABLE')
  assert.equal(posts[2].data.onlyFreeMeal, true)
  assert.equal(posts[2].data.availabilityFilter, 'AVAILABLE')
  posts[2].resolve(stackResponse([]))
  await available
  assert.match(state.stackEmptyTitle.value, /可抢的 0 元/)
  const reset = state.toggleOnlyFreeMeal()
  assert.equal(posts[3].data.onlyFreeMeal, false)
  assert.equal(posts[3].data.availabilityFilter, 'AVAILABLE')
  posts[3].resolve(stackResponse([{ netCost: 8.44, isFreeMeal: false }]))
  await reset
  assert.equal(state.displayedStackRebateList.value[0].netCost, 8.44)
})

for (const entry of ['all', 'reopen']) {
  test(entry + ' restores all stacked offers including >10 yuan and unavailable rows after a narrow search', async () => {
    const { state, posts } = homeHarness()
    state.activeTab.value = 'stackRebate'
    state.currentSearchName.value = '旧店名'
    state.onlyFreeMeal.value = true
    const old = state.setAvailabilityFilter('AVAILABLE')
    if (entry === 'reopen') state.activeTab.value = 'xiaochan'
    const reset = entry === 'all' ? state.setAvailabilityFilter('ALL') : state.handleTabChange('stackRebate')
    const rows = [
      { storeName: '甲', netCost: 0, isFreeMeal: true, bothAvailable: true },
      { storeName: '乙', netCost: 8.44, isFreeMeal: false, bothAvailable: true },
      { storeName: '丙', netCost: 11.60, isFreeMeal: false, bothAvailable: true },
      { storeName: '丁', netCost: 12.30, isFreeMeal: false, bothAvailable: false },
    ]
    posts[1].resolve(stackResponse(rows))
    await reset
    posts[0].resolve(stackResponse([]))
    await old
    const request = posts[1].data
    assert.equal(request.onlyFreeMeal, false)
    assert.equal(request.onlyAvailable, false)
    assert.equal(request.availabilityFilter, 'ALL')
    assert.equal(request.keyword, '')
    assert.equal(request.includeAllPlans, true)
    assert.ok(!('maxNetCost' in request))
    assert.deepEqual(Array.from(state.visibleStackRebateList.value, row => row.netCost), [0, 8.44, 11.6, 12.3])
  })
}

test('returning to cached stack results clears a restrictive filter once without refetching other tabs', async () => {
  const { state, posts, lifecycle, storage } = homeHarness()
  await lifecycle.activated?.()
  assert.equal(posts.length, 0)
  state.activeTab.value = 'stackRebate'
  state.currentSearchName.value = '旧关键词'
  state.onlyFreeMeal.value = true
  const first = state.handleAddressChange('2')
  posts[0].resolve(stackResponse([]))
  await first
  const back = lifecycle.activated?.()
  assert.equal(posts.length, 2)
  assert.equal(posts[1].data.locationId, 2)
  assert.equal(posts[1].data.keyword, '')
  assert.equal(posts[1].data.onlyFreeMeal, false)
  assert.equal(posts[1].data.availabilityFilter, 'ALL')
  posts[1].resolve(stackResponse([{ storeName: '甲', netCost: 10.01, isFreeMeal: false }]))
  await back
  assert.equal(state.visibleStackRebateList.value[0].netCost, 10.01)
  await lifecycle.activated?.()
  assert.equal(posts.length, 2)
  state.onlyFreeMeal.value = true
  storage.setItem('token', 'account-b')
  await lifecycle.activated?.()
  assert.equal(posts.length, 2)
})

test('all tiers of one shop can be inspected, then a refresh restores the preferred plan', async () => {
  const { state, posts } = homeHarness()
  const rows = [
    { storeName: '甲（东门店）', netCost: 8.44, isFreeMeal: false, bothAvailable: true },
    { storeName: '乙', netCost: 9.37, isFreeMeal: false, bothAvailable: true },
    { storeName: '甲（东门店）', netCost: 11.6, isFreeMeal: false, bothAvailable: true },
    { storeName: '甲（西门店）', netCost: 12, isFreeMeal: false, bothAvailable: true },
    { storeName: '甲（东门店）', netCost: 0, isFreeMeal: true, bothAvailable: false },
  ]
  const first = state.handleTabChange('stackRebate')
  posts[0].resolve(stackResponse(rows))
  await first
  const cards = () => state.visibleStackRebateList.value
  assert.equal(cards().length, 3)
  assert.deepEqual(Array.from(cards()[0].plans, row => row.netCost), [8.44, 11.6, 0])
  state.selectStackPlan(0, 1)
  assert.equal(cards()[0].netCost, 11.6)
  assert.equal(cards()[1].netCost, 9.37)
  assert.equal(posts.length, 1)
  const reload = state.handleSearch()
  posts[1].resolve(stackResponse(rows))
  await reload
  assert.equal(cards()[0].netCost, 8.44)
  const free = state.toggleOnlyFreeMeal()
  posts[2].resolve(stackResponse([...rows, { storeName: '历史', isFreeMeal: true, historical: true, netCost: 0 }]))
  await free
  assert.equal(cards().length, 1)
  assert.equal(cards()[0].netCost, 0)
  assert.equal(cards()[0].plans.length, 1)
})

for (const failure of ['network', 'business']) {
  test('a ' + failure + ' failure hides old offers, source details and open comparisons', async () => {
    const { state, posts, api } = homeHarness()
    state.activeTab.value = 'stackRebate'
    api.get = async () => stackResponse({ localFullCount: 42 })
    const first = state.handleSearch()
    posts[0].resolve(stackResponse([{ netCost: 0, isFreeMeal: true }]))
    await first
    state.toggleRatioCompare(0)
    assert.equal(state.poolStatus.value.localFullCount, 42)
    const retry = state.handleSearch()
    if (failure === 'network') posts[1].reject(new Error('timeout'))
    else posts[1].resolve({ data: { success: false, msg: 'unavailable' } })
    await retry
    assert.equal(state.loadError.value, true)
    assert.equal(state.stackRebateLoading.value, false)
    assert.equal(state.stackRebateList.value.length, 0)
    assert.equal(state.poolStatus.value, null)
    assert.ok(!state.expandedRatioCompare.value[0])
  })
}

test('empty state and channel details follow the submitted scope even after editing or switching address', async () => {
  const { state, posts, api } = homeHarness()
  state.activeTab.value = 'stackRebate'
  const past = deferred()
  const statusQueries = []
  api.get = async (_url, params) => {
    statusQueries.push(params)
    return statusQueries.length === 1 ? past.promise : stackResponse({ channelIssues: { '歪麦': 'partial' } })
  }
  state.currentSearchName.value = '  汉堡 大学城  '
  const first = state.handleAddressChange('1')
  state.currentSearchName.value = '正在输入'
  posts[0].resolve(stackResponse([]))
  await first
  assert.match(state.stackEmptyTitle.value, /汉堡 大学城/)
  assert.equal(statusQueries[0].keyword, '汉堡 大学城')
  const second = state.handleAddressChange('2')
  posts[1].resolve(stackResponse([]))
  await second
  past.resolve(stackResponse({ channelIssues: { '小蚕满减': 'timeout' } }))
  await new Promise(resolve => setImmediate(resolve))
  assert.match(state.stackChannelWarnings.value.join(''), /歪麦.*部分/)
  assert.doesNotMatch(state.stackChannelWarnings.value.join(''), /小蚕满减/)
  await state.handleAddressChange('')
  assert.equal(state.poolStatus.value, null)
})

test('an unavailable channel is distinct from no nearby matching pair and from a sold-out plan', () => {
  const { state } = homeHarness()
  state.poolStatus.value = { localFullCount: 0, localRatioCount: 5, channelIssues: { '小蚕满减': 'timeout' } }
  assert.match(state.stackEmptyTitle.value, /未查全/)
  assert.match(state.stackChannelWarnings.value.join(''), /小蚕满减.*超时/)
  state.poolStatus.value = { localFullCount: 12, localRatioCount: 5, channelIssues: {} }
  assert.match(state.stackEmptyTitle.value, /同一家店/)
  const sold = { bothInTime: true, bothAvailable: false, xiaochanStore: { leftNumber: 1 }, ratioStore: { leftNumber: 0 } }
  assert.match(state.stackStockLabel(sold), /名额已满/)
  assert.match(state.stackStockLabel({ ...sold, ratioStore: {} }), /未确认/)
  assert.match(state.stackStockLabel({ ...sold, historical: true }), /历史/)
  assert.match(state.stackStockLabel({ ...sold, bothInTime: false, bothAvailable: true }), /时段/)
})

test('a missing side, a different branch, and an active price filter have distinct explanations', () => {
  const { state } = homeHarness()
  state.submittedStackKeyword.value = '如意馄饨'
  state.poolStatus.value = { matchedFullShopCount: 3, matchedRatioShopCount: 1, pairedShopCount: 0 }
  assert.match(state.stackEmptyDetail.value, /同一家分店/)
  state.poolStatus.value.matchedFullShopCount = 0
  assert.match(state.stackEmptyDetail.value, /只查到比例返/)
  state.poolStatus.value.matchedFullShopCount = 1
  state.poolStatus.value.pairedShopCount = 1
  state.onlyFreeMeal.value = true
  assert.match(state.stackEmptyDetail.value, /取消.*0 元/)
})

test('a slow comparison shows the completed pages once and then replaces them with the final ranking', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const { state, posts } = homeHarness()
  state.activeTab.value = 'stackRebate'
  state.currentSearchName.value = '轻食'
  state.onlyFreeMeal.value = true
  const loading = state.handleAddressChange('2')
  state.currentSearchName.value = '另一家'
  t.mock.timers.tick(5000)
  assert.equal(posts.length, 2)
  assert.deepEqual(posts[1].data, { ...posts[0].data, previewOnly: true })
  posts[1].resolve(stackResponse([{ storeName: '轻食甲', isFreeMeal: true }]))
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(state.stackRebateLoading.value, true)
  assert.equal(state.displayedStackRebateList.value[0].storeName, '轻食甲')
  t.mock.timers.tick(10000)
  assert.equal(posts.length, 2)
  posts[0].resolve(stackResponse([{ storeName: '轻食乙', isFreeMeal: true }]))
  await loading
  assert.equal(state.stackRebateLoading.value, false)
  assert.equal(state.displayedStackRebateList.value[0].storeName, '轻食乙')
})

test('an empty early preview gets one more read of the same pool while later pages are coming in', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const { state, posts } = homeHarness()
  state.activeTab.value = 'stackRebate'
  const loading = state.handleAddressChange('2')
  t.mock.timers.tick(4500)
  posts[1].resolve(stackResponse([]))
  await new Promise(resolve => setImmediate(resolve))
  t.mock.timers.tick(6000)
  assert.equal(posts.length, 3)
  assert.deepEqual(posts[2].data, { ...posts[0].data, previewOnly: true })
  posts[2].resolve(stackResponse([{ storeName: '先到', netCost: 12 }]))
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(state.visibleStackRebateList.value[0].storeName, '先到')
  t.mock.timers.tick(15000)
  assert.equal(posts.length, 3)
  posts[0].resolve(stackResponse([{ storeName: '先到', netCost: 9 }, { storeName: '后到', netCost: 11 }]))
  await loading
  assert.equal(state.visibleStackRebateList.value.length, 2)
  assert.equal(state.visibleStackRebateList.value[0].netCost, 9)
})

test('a late preview cannot overwrite the final result or revive an old request', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const { state, posts } = homeHarness()
  state.activeTab.value = 'stackRebate'
  const loading = state.handleAddressChange('2')
  t.mock.timers.tick(5000)
  assert.equal(posts.length, 2)
  posts[0].resolve(stackResponse([{ storeName: '正式结果' }]))
  await loading
  posts[1].resolve(stackResponse([{ storeName: '晚到的预览' }]))
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(state.stackRebateList.value[0].storeName, '正式结果')
  const retry = state.handleSearch()
  await state.handleAddressChange('')
  t.mock.timers.tick(8000)
  assert.equal(posts.length, 3)
  posts[2].resolve(stackResponse([{ storeName: '已切换' }]))
  await retry
  assert.equal(state.stackRebateList.value.length, 0)
})
