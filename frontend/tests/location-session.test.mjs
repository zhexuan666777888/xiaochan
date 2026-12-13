import assert from 'node:assert/strict'
import test from 'node:test'
import * as vue from 'vue'
import { deferred, loadSource, memoryStorage } from './helpers.mjs'

function locationHarness() {
  const storage = memoryStorage({ token: 'account-a' })
  const requests = []
  const messages = []
  const lifecycle = {}
  let validate
  const component = loadSource('src/views/LocationView.vue', {
    imports: {
      vue: { ...vue, inject: () => ({}), onMounted() {},
        onBeforeUnmount: callback => { lifecycle.beforeUnmount = callback } },
      'element-plus': { ElMessage: {
        success: message => messages.push(message), warning() {}, error() {}, info() {},
      }, ElMessageBox: {} },
      '../api': { __esModule: true, default: {
        post(url, data, config) {
          const request = { url, data, config, ...deferred() }
          requests.push(request)
          return request.promise
        },
        get: async url => {
          requests.push({ url })
          return { data: { success: true, data: [] } }
        },
      } },
      '@/composables/useGeolocation': {},
    },
    globals: { localStorage: storage },
  }).default
  const state = component.setup({}, { expose() {} })
  state.formRef.value = { validate: callback => { validate = callback }, resetFields() {} }
  Object.assign(state.form, { name: '地址 A', address: '地址 A', cityCode: 321200,
    longitude: '119.1', latitude: '32.1' })
  return { state, storage, requests, messages, lifecycle, validate: valid => validate(valid) }
}

test('address validation from an old account cannot add an address to the new account', async () => {
  const h = locationHarness()
  await h.state.submitForm()
  h.storage.setItem('token', 'account-b')
  const pending = h.validate(true)
  h.requests[0]?.resolve({ data: { success: true } })
  await pending
  assert.equal(h.requests.length, 0)
})

test('an unmounted address form cannot submit after asynchronous validation', async () => {
  const h = locationHarness()
  await h.state.submitForm()
  h.lifecycle.beforeUnmount?.()
  const pending = h.validate(true)
  h.requests[0]?.resolve({ data: { success: true } })
  await pending
  assert.equal(h.requests.length, 0)
})

test('a successful address request from an old account cannot trigger new account reads', async () => {
  const h = locationHarness()
  await h.state.submitForm()
  const pending = h.validate(true)
  assert.equal(h.requests.length, 1)
  h.storage.setItem('token', 'account-b')
  h.requests[0].resolve({ data: { success: true } })
  await pending
  assert.equal(h.requests.length, 1)
  assert.deepEqual(h.messages, [])
})

test('address submission still saves and refreshes for the initiating account', async () => {
  const h = locationHarness()
  await h.state.submitForm()
  const pending = h.validate(true)
  assert.equal(h.requests[0].url, '/api/location')
  const requestToken = h.requests[0].config?.headers?.token
  h.requests[0].resolve({ data: { success: true } })
  await pending
  assert.equal(requestToken, 'account-a')
  assert.equal(h.requests.length, 2)
  assert.deepEqual(h.messages, ['地址新增成功'])
})
