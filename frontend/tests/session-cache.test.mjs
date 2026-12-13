import assert from 'node:assert/strict'
import test from 'node:test'
import * as vue from 'vue'
import * as vueRouter from 'vue-router'
import { homeHarness, loadSource, memoryStorage } from './helpers.mjs'

function renderer() {
  const detach = node => {
    if (node.parent) node.parent.children.splice(node.parent.children.indexOf(node), 1)
  }
  return vue.createRenderer({
    createElement: type => ({ type, children: [], parent: null }),
    createText: text => ({ text, parent: null }),
    createComment: text => ({ text, parent: null }),
    setText: (node, text) => { node.text = text },
    setElementText: (node, text) => { node.text = text },
    patchProp() {},
    parentNode: node => node.parent,
    nextSibling: node => node.parent?.children[node.parent.children.indexOf(node) + 1] ?? null,
    insert(node, parent, anchor) {
      detach(node)
      const index = anchor ? parent.children.indexOf(anchor) : -1
      parent.children.splice(index < 0 ? parent.children.length : index, 0, node)
      node.parent = parent
    },
    remove: detach,
  })
}

test('home is cached within an account and discarded when another account signs in', async () => {
  const storage = memoryStorage({ token: 'account-a' })
  const route = vue.reactive({ path: '/', fullPath: '/', meta: {} })
  let homeMounts = 0
  const Home = { name: 'HomeView', setup() {
    homeMounts++
    return () => vue.h('div', storage.getItem('token'))
  } }
  const Login = { render: () => vue.h('div', 'login') }
  const Other = { render: () => vue.h('div', 'other') }
  const App = loadSource('src/App.vue', {
    inlineTemplate: true,
    imports: { vue: { ...vue, Transition: { inheritAttrs: false, setup: (_, { slots }) => () => slots.default() } },
      'vue-router': { useRoute: () => route, useRouter: () => ({ replace() {} }) },
      './components/NavBar.vue': { render: () => null },
    },
    globals: { localStorage: storage, window: new EventTarget() },
  }).default
  const app = renderer().createApp(App)
  app.component('router-view', { setup: (_, { slots }) => () => slots.default({ Component: route.path === '/' ? Home : route.path === '/login' ? Login : Other }) })
  app.mount({ children: [] })
  route.path = route.fullPath = '/location'
  await vue.nextTick()
  route.path = route.fullPath = '/'
  await vue.nextTick()
  assert.equal(homeMounts, 1, 'same-account navigation retains the home instance')
  storage.removeItem('token')
  route.path = route.fullPath = '/login'
  await vue.nextTick()
  storage.setItem('token', 'account-b')
  route.path = route.fullPath = '/'
  await vue.nextTick()
  assert.equal(homeMounts, 2, 'a new account must load a fresh home instance')
  app.unmount()
})

async function liveSessionHarness() {
  const storage = memoryStorage({ token: 'account-a' })
  const browserWindow = new EventTarget()
  const homes = []
  const Home = { name: 'HomeView', setup() {
    const home = homeHarness({ storage })
    home.state.storeList.value = [{ name: storage.getItem('token') }]
    homes.push(home)
    return () => vue.h('div', home.state.storeList.value[0]?.name)
  } }
  const Login = { render: () => vue.h('div', 'login') }
  const cache = new Map()
  const globals = { localStorage: storage, window: browserWindow, document: { getElementById: () => null } }
  const router = loadSource('src/router/index.ts', { cache, globals,
    imports: { 'vue-router': { ...vueRouter,
      createWebHistory: vueRouter.createMemoryHistory,
      createRouter: options => vueRouter.createRouter({ ...options, routes: options.routes.map(route => ({
        ...route, component: route.name === 'home' ? Home : Login,
      })) }),
    } },
  }).default
  await router.push('/')
  const App = loadSource('src/App.vue', { cache, globals, inlineTemplate: true,
    imports: { vue: { ...vue, Transition: { inheritAttrs: false, setup: (_, { slots }) => () => slots.default() } },
      'vue-router': vueRouter,
      './components/NavBar.vue': { render: () => null },
    },
  }).default
  const app = renderer().createApp(App)
  app.use(router)
  app.mount({ children: [] })
  function changeFromOtherTab(token) {
    if (token) storage.setItem('token', token)
    else storage.removeItem('token')
    browserWindow.dispatchEvent(Object.assign(new Event('storage'), { key: 'token', storageArea: storage }))
  }
  return { app, router, storage, homes, changeFromOtherTab }
}

test('another browser tab changing the token replaces cached home without changing the route', async () => {
  const { app, router, homes, changeFromOtherTab } = await liveSessionHarness()
  try {
    changeFromOtherTab('account-b')
    await vue.nextTick()
    assert.equal(router.currentRoute.value.fullPath, '/')
    assert.equal(homes.length, 2)
    assert.equal(homes[1].state.storeList.value[0].name, 'account-b')
    homes[1].state.handleSearch()
    assert.equal(homes[1].posts.length, 1, 'the new home can issue its own account request')
    changeFromOtherTab('account-b')
    await vue.nextTick()
    assert.equal(homes.length, 2, 'same-token storage events preserve the home cache')
  } finally {
    app.unmount()
  }
})

test('a same-route token bookmark replaces cached home even when URL cleanup is a duplicated navigation', async () => {
  const { app, router, storage, homes } = await liveSessionHarness()
  try {
    const result = await router.push('/?token=account-b')
    await vue.nextTick()
    assert.equal(vueRouter.isNavigationFailure(result, vueRouter.NavigationFailureType.duplicated), true)
    assert.equal(router.currentRoute.value.fullPath, '/')
    assert.equal(storage.getItem('token'), 'account-b')
    assert.equal(homes.length, 2)
    assert.equal(homes[1].state.storeList.value[0].name, 'account-b')
    homes[1].state.handleSearch()
    assert.equal(homes[1].posts.length, 1)
  } finally {
    app.unmount()
  }
})

test('signing out in another browser tab removes the active protected page', async () => {
  const { app, router, changeFromOtherTab } = await liveSessionHarness()
  try {
    changeFromOtherTab(null)
    await new Promise(resolve => setImmediate(resolve))
    assert.equal(router.currentRoute.value.path, '/login')
  } finally {
    app.unmount()
  }
})
