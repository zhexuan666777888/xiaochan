import assert from 'node:assert/strict'
import test from 'node:test'
import { deferred, homeHarness, storeResponse } from './helpers.mjs'

for (const tab of ['xiaochan', 'meituan']) {
  test(`${tab}: first-page failure remains a visible load error`, async () => {
    const { state, posts } = homeHarness()
    state.activeTab.value = tab
    const pending = state.handleSearch()
    posts[0].reject(new Error('upstream unavailable'))
    await pending
    assert.equal(state.loadError.value, true)
    assert.equal(state.loading.value, false)
    assert.equal(state.storeList.value.length, 0)
  })

  test(`${tab}: source belongs to the displayed response`, async () => {
    const { state, posts } = homeHarness()
    state.activeTab.value = tab
    const pending = state.handleSearch()
    const response = storeResponse(tab, 'historical store')
    response.headers['x-xc-source'] = 'snapshot'
    posts[0].resolve(response)
    await pending
    assert.equal(state.xiaochanSource.value, 'snapshot')
  })
}

for (const tab of ['xiaochan', 'meituan', 'waimai', 'xiaoxiao', 'favorite', 'stackRebate']) {
  test(`${tab}: switching address ignores the previous address response`, async () => {
    const { state, posts } = homeHarness()
    state.activeTab.value = tab
    const first = state.handleAddressChange('1')
    const second = state.handleAddressChange('2')
    assert.equal(posts[0].data.locationId, 1)
    assert.equal(posts[1].data.locationId, 2)
    posts[1].resolve(storeResponse(tab, 'new-address'))
    await second
    posts[0].resolve(storeResponse(tab, 'old-address'))
    await first
    const list = tab === 'stackRebate' ? state.stackRebateList : state.storeList
    assert.equal(list.value[0].name, 'new-address')
  })
}

test('an old failed load cannot clear the loading state of a newer request', async () => {
  const { state, posts } = homeHarness()
  const first = state.handleAddressChange('1')
  const second = state.handleAddressChange('2')
  posts[0].reject(new Error('Old request failed'))
  await first
  assert.equal(state.loading.value, true)
  posts[1].resolve(storeResponse('xiaochan', 'new-address'))
  await second
  assert.equal(state.loading.value, false)
})

test('switching channels ignores an earlier channel response', async () => {
  const { state, posts } = homeHarness()
  const first = state.handleSearch()
  const second = state.handleTabChange('meituan')
  posts[1].resolve(storeResponse('meituan', 'meituan-result'))
  await second
  posts[0].resolve(storeResponse('xiaochan', 'xiaochan-result'))
  await first
  assert.equal(state.storeList.value[0].name, 'meituan-result')
})

test('clearing the address invalidates a pending result', async () => {
  const { state, posts } = homeHarness()
  const pending = state.handleAddressChange('1')
  await state.handleAddressChange('')
  posts[0].resolve(storeResponse('xiaochan', 'old-address'))
  await pending
  assert.equal(state.storeList.value.length, 0)
  assert.equal(state.loading.value, false)
})

test('unmounting invalidates an outstanding list response', async () => {
  const { state, posts, lifecycle } = homeHarness()
  const pending = state.handleSearch()
  lifecycle.beforeUnmount()
  posts[0].resolve(storeResponse('xiaochan', 'old-session'))
  await pending
  assert.equal(state.storeList.value.length, 0)
})

test('an address initialization from an old session cannot issue a new account request', async () => {
  const { state, posts, storage, api } = homeHarness()
  const addressRequest = deferred()
  api.get = () => addressRequest.promise
  const pending = state.loadDefaultAddress()
  storage.setItem('token', 'account-b')
  addressRequest.resolve({ data: { success: true, data: state.addressOptions.value } })
  await pending
  assert.equal(posts.length, 0)
  assert.equal(state.selectedAddress.value, null)
})

test('pool status uses the same saved location and city as the stack comparison', async () => {
  const { state, posts, api } = homeHarness()
  let statusParams
  api.get = async (_url, params) => {
    statusParams = params
    return { data: { success: true, data: null } }
  }
  state.activeTab.value = 'stackRebate'
  const pending = state.handleAddressChange('2')
  posts[0].resolve(storeResponse('stackRebate', 'new-address'))
  await pending
  assert.equal(statusParams.locationId, posts[0].data.locationId)
  assert.equal(statusParams.cityCode, posts[0].data.cityCode)
})

test('changing account while confirming store ignore prevents an ignore for the new account', async () => {
  const { state, posts, storage, dialogs } = homeHarness()
  const confirmation = deferred()
  dialogs.confirm = () => confirmation.promise
  const pending = state.handleIgnore({ uniqId: 'store-a', name: '店铺 A', type: 1 })
  storage.setItem('token', 'account-b')
  confirmation.resolve()
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(posts.length, 0)
  await pending
})
