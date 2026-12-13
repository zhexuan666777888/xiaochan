import assert from 'node:assert/strict'
import test from 'node:test'
import * as vue from 'vue'
import { deferred, loadSource, memoryStorage } from './helpers.mjs'

function operationHarness(page = 'navbar', confirm = async () => {}) {
  const storage = memoryStorage({ token: 'account-a', username: 'Alice' })
  const requests = [], statusReads = [], successes = [], redirects = []
  let reloads = 0
  function request(method, url, data, config) {
    const pending = { method, url, data, config, ...deferred() }
    requests.push(pending)
    return pending.promise
  }
  const component = loadSource(page === 'navbar' ? 'src/components/NavBar.vue' : 'src/views/LoginView.vue', {
    imports: {
      vue: { ...vue, inject: () => ({}), onMounted() {}, onUnmounted() {} },
      'vue-router': { useRoute: () => ({ query: {} }), useRouter: () => ({ push: target => redirects.push(target) }) },
      'element-plus': { ElMessage: { success: value => successes.push(value), warning() {}, error() {} }, ElMessageBox: { confirm } },
      '@/composables/useClipboard': {},
      '../api': {
        post: (url, data, config) => request('POST', url, data, config),
        get: (url, data, config) => {
          if (url === '/api/user/getUserInfo') return request('GET', url, data, config)
          statusReads.push(url)
          return Promise.resolve({ data: { success: true, data: {} } })
        },
      },
    },
    globals: { localStorage: storage, window: { location: { reload: () => { reloads++ } } } },
  }).default
  const state = component.setup({}, { expose() {} })
  if (page === 'navbar') {
    state.existingForm.value.token = 'candidate-token'
    state.registerForm.value = { spt: 'SPT_test_only', code: '1234' }
    state.pwdForm.value = { oldPassword: 'old-secret', newPassword: 'new-secret', confirmPassword: 'new-secret' }
    state.waimaiForm.value.token = 'test-channel-wm'
    state.xiaoxiaoForm.value.token = 'test-channel-xx'
  } else {
    state.username.value = 'Alice'
    state.password.value = state.confirmPassword.value = 'test-password'
    state.tokenInput.value = 'candidate-token'
  }
  function switchAccount() {
    storage.setItem('token', 'account-b')
    storage.setItem('username', 'Bob')
  }
  return { state, storage, requests, statusReads, successes, redirects, reloads: () => reloads, switchAccount }
}

const operations = [
  { label: 'reset token', method: 'handleResetToken', accountBound: true },
  { label: 'bind push', method: 'handleRegisterConfirm', accountBound: true },
  { label: 'unbind push', method: 'handleUnbindSpt', accountBound: true },
  { label: 'change password', method: 'handleChangePassword', accountBound: true },
  { label: 'save Waimai token', method: 'handleWaimaiSave', accountBound: true },
  { label: 'save Xiaoxiao token', method: 'handleXiaoxiaoSave', accountBound: true },
  { label: 'test push', method: 'handleTestPush', accountBound: true },
  { label: 'manual token login', method: 'handleExistingConfirm' },
  { label: 'password login', method: 'submit', page: 'login' },
  { label: 'register account', method: 'submit', page: 'login', register: true },
  { label: 'token login', method: 'loginByToken', page: 'login' },
]

for (const operation of operations) {
  test(`${operation.label}: an old successful response cannot commit into the replacement session`, async () => {
    const fixture = operationHarness(operation.page)
    if (operation.register) fixture.state.mode.value = 'register'
    const pending = fixture.state[operation.method]()
    await new Promise(resolve => setImmediate(resolve))
    assert.equal(fixture.requests.length, 1)
    fixture.switchAccount()
    fixture.requests[0].resolve({ data: { success: true, data: { token: 'account-a-new', username: 'Alice', verified: true } } })
    await pending
    assert.equal(fixture.storage.getItem('token'), 'account-b')
    assert.equal(fixture.storage.getItem('username'), 'Bob')
    assert.equal(fixture.reloads(), 0)
    assert.equal(fixture.redirects.length, 0)
    assert.equal(fixture.successes.length, 0)
    assert.equal(fixture.statusReads.length, 0)
    if (operation.accountBound) assert.equal(fixture.requests[0].config?.headers?.token, 'account-a')
  })
}

for (const [label, method, form] of [
  ['manual token validation', 'handleExistingConfirm', 'existingFormRef'],
  ['push binding validation', 'handleRegisterConfirm', 'registerFormRef'],
  ['password validation', 'handleChangePassword', 'pwdFormRef'],
  ['push unbind confirmation', 'handleUnbindSpt', null],
]) {
  test(`${label}: changing account while waiting prevents the request`, async () => {
    const gate = deferred()
    const fixture = operationHarness('navbar', () => gate.promise)
    if (form) fixture.state[form].value = { validate: () => gate.promise }
    const pending = fixture.state[method]()
    fixture.switchAccount()
    gate.resolve()
    await new Promise(resolve => setImmediate(resolve))
    assert.equal(fixture.requests.length, 0)
    await pending
  })
}
