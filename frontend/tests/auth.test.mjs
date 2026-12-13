import assert from 'node:assert/strict'
import test from 'node:test'
import axios from 'axios'
import * as vueRouter from 'vue-router'
import * as vue from 'vue'
import { deferred, loadSource, memoryStorage } from './helpers.mjs'

function routerHarness(initial = {}) {
  const storage = memoryStorage(initial)
  const router = loadSource('src/router/index.ts', {
    globals: { localStorage: storage, document: { getElementById: () => null } },
    imports: { 'vue-router': { ...vueRouter,
      createWebHistory: vueRouter.createMemoryHistory,
      createRouter: options => vueRouter.createRouter({ ...options, routes: options.routes.map(route => ({ ...route, component: { render: () => null } })) }),
    } },
  }).default
  return { router, storage }
}

test('token bookmarks authenticate before the protected route guard and retain other URL state', async () => {
  const { router, storage } = routerHarness()
  await router.push('/?token=bookmark-token&view=all#stores')
  assert.equal(router.currentRoute.value.path, '/')
  assert.equal(storage.getItem('token'), 'bookmark-token')
  assert.equal(router.currentRoute.value.query.token, undefined)
  assert.equal(router.currentRoute.value.query.view, 'all')
  assert.equal(router.currentRoute.value.hash, '#stores')
})

test('a token bookmark replaces the prior account without retaining its display name', async () => {
  const { router, storage } = routerHarness({ token: 'old-token', username: 'old-user' })
  await router.push('/monitor?token=new-token')
  assert.equal(storage.getItem('token'), 'new-token')
  assert.equal(storage.getItem('username'), null)
  assert.equal(router.currentRoute.value.path, '/monitor')
})

test('an empty token still redirects a visitor to login', async () => {
  const { router, storage } = routerHarness()
  await router.push('/monitor?token=%20')
  assert.equal(router.currentRoute.value.path, '/login')
  assert.equal(storage.getItem('token'), null)
})

function apiHarness() {
  const storage = memoryStorage({ token: 'account-a', username: 'Alice' })
  const messages = [], redirects = []
  const api = loadSource('src/api/index.ts', {
    imports: { axios, 'element-plus': { ElMessage: { error: message => messages.push(message) } },
      '../router': { push: target => redirects.push(target) } },
    globals: { localStorage: storage, window: { location: { pathname: '/', search: '' } } },
  }).default
  return { api, storage, messages, redirects }
}

test('silent refresh does not repeatedly toast during an outage but manual failures still do', async () => {
  const { api, messages } = apiHarness()
  const adapter = async config => { throw Object.assign(new Error('offline'), { config }) }
  await assert.rejects(api.get('/api/refresh/status', {}, { silent: true, adapter }))
  assert.equal(messages.length, 0)
  await assert.rejects(api.get('/api/refresh/status', {}, { adapter }))
  assert.equal(messages.length, 1)
})

test('an explicit token header is not overwritten by the stored account token', async () => {
  const { api } = apiHarness()
  let sentToken
  await api.get('/api/user/getUserInfo', undefined, {
    headers: { token: 'candidate-token' },
    adapter: async config => {
      sentToken = config.headers.get('token')
      return { status: 200, statusText: 'OK', data: { success: true }, headers: {}, config }
    },
  })
  assert.equal(sentToken, 'candidate-token')
})

async function pendingUnauthorized(api, headers) {
  const started = deferred(), result = deferred()
  const promise = api.get('/api/location', undefined, { headers,
    adapter: config => {
      started.resolve(config)
      return result.promise
    },
  })
  const config = await started.promise
  return { promise, fail: () => result.reject(Object.assign(new Error('Unauthorized'), {
    config, response: { status: 401, data: { msg: '凭据无效' }, config },
  })) }
}

test('a late 401 from the old account cannot erase a newly signed-in account', async () => {
  const { api, storage, redirects } = apiHarness()
  const request = await pendingUnauthorized(api)
  storage.setItem('token', 'account-b')
  storage.setItem('username', 'Bob')
  request.fail()
  await assert.rejects(request.promise)
  assert.equal(storage.getItem('token'), 'account-b')
  assert.equal(storage.getItem('username'), 'Bob')
  assert.equal(redirects.length, 0)
})

test('rejecting an explicitly tested token preserves the current session', async () => {
  const { api, storage, redirects, messages } = apiHarness()
  const request = await pendingUnauthorized(api, { token: 'candidate-token' })
  request.fail()
  await assert.rejects(request.promise)
  assert.equal(storage.getItem('token'), 'account-a')
  assert.equal(redirects.length, 0)
  assert.equal(messages.length, 1)
})

test('a 401 for the current account still clears credentials and redirects once', async () => {
  const { api, storage, redirects } = apiHarness()
  const first = await pendingUnauthorized(api)
  const second = await pendingUnauthorized(api)
  first.fail()
  await assert.rejects(first.promise)
  second.fail()
  await assert.rejects(second.promise)
  assert.equal(storage.getItem('token'), null)
  assert.equal(storage.getItem('username'), null)
  assert.equal(redirects.length, 1)
})

test('a different account that expires immediately still receives its own login redirect', async () => {
  const { api, storage, redirects } = apiHarness()
  const first = await pendingUnauthorized(api)
  first.fail()
  await assert.rejects(first.promise)
  storage.setItem('token', 'account-b')
  const second = await pendingUnauthorized(api)
  second.fail()
  await assert.rejects(second.promise)
  assert.equal(redirects.length, 2)
})

test('an explicitly pinned current-session token still expires the current session on 401', async () => {
  const { api, storage, redirects } = apiHarness()
  const request = await pendingUnauthorized(api, { token: 'account-a' })
  request.fail()
  await assert.rejects(request.promise)
  assert.equal(storage.getItem('token'), null)
  assert.equal(redirects.length, 1)
})

for (const path of ['src/views/LoginView.vue', 'src/components/NavBar.vue']) {
  test(`${path}: token validation uses the candidate header without putting it in query params`, async () => {
    let request
    const component = loadSource(path, {
      imports: {
        vue: { ...vue, inject: () => ({}), onMounted() {}, onUnmounted() {} },
        'vue-router': { useRoute: () => ({ query: {} }), useRouter: () => ({ push() {} }) },
        'element-plus': { ElMessage: { success() {}, warning() {} } },
        '@/composables/useClipboard': {},
        '../api': { get: async (...args) => {
          request = args
          return { data: { success: true, data: {} } }
        } },
      },
      globals: { localStorage: memoryStorage({ token: 'account-a' }), window: { location: { reload() {} } } },
    }).default
    const state = component.setup({}, { expose() {} })
    if (path.includes('LoginView')) {
      state.tokenInput.value = 'candidate-token'
      await state.loginByToken()
    } else {
      state.existingForm.value.token = 'candidate-token'
      await state.handleExistingConfirm()
    }
    assert.equal(request[1]?.token, undefined)
    assert.equal(request[2]?.headers?.token, 'candidate-token')
  })
}

test('a previous account user-info response cannot overwrite the new account display name', async () => {
  const storage = memoryStorage({ token: 'account-a', username: 'Alice' })
  const response = deferred()
  const component = loadSource('src/components/NavBar.vue', {
    imports: {
      vue: { ...vue, inject: () => ({}), onMounted() {}, onUnmounted() {} },
      'vue-router': { useRoute: () => ({ query: {} }) },
      'element-plus': {},
      '@/composables/useClipboard': {},
      '../api': { get: () => response.promise },
    },
    globals: { localStorage: storage },
  }).default
  const state = component.setup({}, { expose() {} })
  const pending = state.loadUserInfo()
  storage.setItem('token', 'account-b')
  storage.setItem('username', 'Bob')
  response.resolve({ data: { success: true, data: { username: 'Alice' } } })
  await pending
  assert.equal(storage.getItem('username'), 'Bob')
})
