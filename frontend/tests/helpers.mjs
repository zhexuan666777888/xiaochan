import fs from 'node:fs'
import vm from 'node:vm'
import { createRequire } from 'node:module'
import { posix } from 'node:path'
import ts from 'typescript'
import { compileScript, parse } from '@vue/compiler-sfc'
import * as vue from 'vue'

const require = createRequire(import.meta.url)

export function memoryStorage(initial = {}) {
  const values = new Map(Object.entries(initial))
  return {
    getItem: key => values.get(key) ?? null,
    setItem: (key, value) => values.set(key, String(value)),
    removeItem: key => values.delete(key),
  }
}

// Execute the real source, replacing only browser/UI/network boundaries.
export function loadSource(path, { imports = {}, globals = {}, inlineTemplate = false, cache = new Map() } = {}) {
  if (cache.has(path)) return cache.get(path)
  const filename = new URL(`../${path}`, import.meta.url)
  let source = fs.readFileSync(filename, 'utf8')
  if (path.endsWith('.vue')) {
    const { descriptor } = parse(source)
    source = compileScript(descriptor, { id: path, inlineTemplate }).content
  }
  source = source.replaceAll('import.meta.env.BASE_URL', "'/'")
  const output = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
  }).outputText
  const module = { exports: {} }
  cache.set(path, module.exports)
  vm.runInNewContext(output, {
    module, exports: module.exports,
    require: name => {
      if (Object.hasOwn(imports, name)) return imports[name]
      if (name.startsWith('.')) {
        const base = posix.normalize(posix.join(posix.dirname(path), name))
        const dependency = [base, `${base}.ts`, `${base}/index.ts`]
          .find(candidate => fs.existsSync(new URL(`../${candidate}`, import.meta.url)))
        if (dependency) return loadSource(dependency, { imports, globals, cache })
      }
      return require(name)
    },
    console, setTimeout, clearTimeout, URLSearchParams,
    ...globals,
  }, { filename: filename.pathname })
  return module.exports
}

export function deferred() {
  let resolve, reject
  const promise = new Promise((res, rej) => { resolve = res; reject = rej })
  return { promise, resolve, reject }
}

export function homeHarness({ storage = memoryStorage({ token: 'account-a' }), globals = {} } = {}) {
  const posts = []
  const lifecycle = {}
  const dialogs = {}
  const routes = []
  const api = {
    post(url, data, config) {
      const request = { url, data: JSON.parse(JSON.stringify(data)), config, ...deferred() }
      posts.push(request)
      return request.promise
    },
    get: async () => ({ data: { success: true, data: null } }),
  }
  const component = loadSource('src/views/HomeView.vue', {
    imports: {
      vue: { ...vue, inject: () => ({ waitForAuth: async () => {} }),
        onMounted: cb => { lifecycle.mounted = cb },
        onBeforeUnmount: cb => { lifecycle.beforeUnmount = cb },
        onActivated: cb => { lifecycle.activated = cb },
        onDeactivated: cb => { lifecycle.deactivated = cb },
      },
      'vue-router': { useRouter: () => ({ push: route => routes.push(route) }) },
      'element-plus': { ElMessage: { error() {}, warning() {}, info() {}, success() {} }, ElMessageBox: dialogs },
      '../api': { __esModule: true, default: api, takeXiaochanSource: () => '' },
      '@/constants/platform': {},
      '@/composables/useClipboard': {},
      '@/composables/useGeolocation': {},
    },
    globals: { localStorage: storage, ...globals },
  }).default
  const state = component.setup({}, { expose() {} })
  state.addressOptions.value = [
    { id: 1, name: '地址一', cityCode: 321200, latitude: '32.1', longitude: '119.1' },
    { id: 2, name: '地址二', cityCode: 321200, latitude: '32.2', longitude: '119.2' },
  ]
  return { state, posts, lifecycle, storage, api, dialogs, routes }
}

export function storeResponse(tab, name) {
  const items = [{ uniqId: name, name }]
  const data = tab === 'favorite' ? { records: items, total: 1 }
    : ['meituan', 'waimai', 'xiaoxiao'].includes(tab) ? { storeInfos: items, pagePvId: name, scrollPageData: { cursor: name }, requestId: name }
    : items
  return { data: { success: true, data }, headers: {} }
}
