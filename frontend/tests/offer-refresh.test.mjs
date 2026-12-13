import assert from 'node:assert/strict'
import test from 'node:test'
import { homeHarness, deferred } from './helpers.mjs'

const settle = () => new Promise(resolve => setImmediate(resolve))
const confirmed = Date.UTC(2026, 11, 12, 3, 17, 5)
const response = (data,source = 'cache') => ({
  data: { success: true, data },
  headers: { 'x-xc-refresh': '1', 'x-xc-confirmed-at': String(confirmed), 'x-xc-source': source },
})
const status = (locationId,mode = 'STANDARD') => ({
  locationId, active: true, mode, confirmedAt: confirmed, plan: { listMinutes: 5, favoriteMinutes: 2, channelMinutes: 3 },
  windows: [], totals: {}, source: 'cache',
})

function testPage(tab = 'stackRebate') {
  const timers = new Map(), listeners = new Map(), gets = []
  const document = { hidden: false, addEventListener: (k, fn) => listeners.set(k,fn),
    removeEventListener: k => listeners.delete(k) }
  const ctx = homeHarness({ globals: { document, setTimeout(fn, ms) { timers.set(fn,ms); return fn },
    clearTimeout(fn) { timers.delete(fn) } } })
  ctx.state.activeTab.value = tab
  ctx.api.get = async (url, params, config) => {
    gets.push({ url,params,config })
    return response(url === '/api/refresh/status' ? status(params.locationId) : { confirmedAt: { '小蚕满减': confirmed } })
  }
  async function tick() {
    const job = Array.from(timers).find(([,ms]) => ms===15_000)
    if (!job) return false
    timers.delete(job[0]); void job[0](); await settle()
    return true
  }
  async function open(rows,modern=true) {
    const pending=ctx.state.handleAddressChange('1')
    ctx.posts.at(-1).resolve(modern ? response(rows) : {data:{success:true,data:rows},headers:{}})
    await pending; await settle()
  }
  return { ...ctx, timers, gets, tick, open, document, listeners }
}

test('the running older backend never gets settings or background list requests', async () => {
  for (const tab of ['stackRebate','xiaochan']) {
    const p = testPage(tab)
    await p.open([],false)
    assert.equal(p.gets.some(req => req.url.includes('/refresh/')),false)
    assert.equal(await p.tick(),false)
    assert.equal(p.posts.length,1)
    p.lifecycle.beforeUnmount()
  }
})

test('opening a stock chart remembers the selected location and source', async () => {
  const p=testPage('xiaochan')
  await p.open([])
  p.state.handleRecord({name:'午饭',uniqId:'A',storeTypeEnum:'XC_MANJIAN'})
  assert.equal(p.routes[0].query.locationId,1)
  assert.equal(p.routes[0].query.storeType,'XC_MANJIAN')
  p.lifecycle.beforeUnmount()
})

test('a visible stack reads only local data using the submitted scope, retaining selected plans after sorting', async () => {
  const p=testPage()
  const rows=[{storeName:'甲',netCost:7,ratioPlatformName:'歪麦'},{storeName:'甲',netCost:9,ratioPlatformName:'晓晓'},
    {storeName:'乙',netCost:12,ratioPlatformName:'晓晓'}]
  p.state.stackKeyword.value='午饭'
  await p.open(rows)
  assert.equal(p.state.refreshStatus.value.confirmedAt,confirmed)
  p.state.selectStackPlan(0,1)
  p.state.stackKeyword.value='还没有提交'
  assert.ok(await p.tick())
  assert.equal(p.posts[1].data.locationId,1)
  assert.equal(p.posts[1].data.keyword,'午饭')
  assert.equal(p.posts[1].data.localOnly,true)
  assert.equal(p.posts[1].config.silent,true)
  assert.equal(p.state.stackRebateLoading.value,false)
  assert.equal(p.state.displayedStackRebateList.value[0].netCost,9)
  assert.equal(await p.tick(),false)
  p.posts[1].resolve(response([rows[2],rows[0],{...rows[1],netCost:8}]))
  await settle()
  assert.equal(p.state.displayedStackRebateList.value[1].netCost,8)
  assert.equal(p.state.stackKeyword.value,'还没有提交')
  assert.equal(p.state.refreshStatus.value.confirmedAt,confirmed)
  p.lifecycle.deactivated()
  assert.equal(await p.tick(),false)
  p.lifecycle.beforeUnmount()
})

test('late automatic results and settings from another address cannot be shown', async () => {
  const p=testPage()
  await p.open([{ storeName:'甲' }])
  assert.ok(await p.tick())
  const pending=p.state.handleAddressChange('2')
  p.posts[2].resolve(response([{storeName:'乙'}]))
  await pending; await settle()
  p.posts[1].resolve(response([{storeName:'旧'}]))
  await settle()
  assert.equal(p.state.stackRebateList.value[0].storeName,'乙')
  assert.equal(p.state.refreshStatus.value.locationId,2)
  const change=p.state.changeRefreshMode('ACTIVE')
  assert.equal(p.posts[3].url,'/api/refresh/mode')
  assert.deepEqual(p.posts[3].data,{locationId:2,mode:'ACTIVE'})
  await p.state.handleAddressChange('')
  p.posts[3].resolve(response(status(2,'ACTIVE')))
  await change
  assert.equal(p.state.refreshStatus.value,null)
  assert.equal(await p.tick(),false)
})

test('a failed sync preserves the visible result as history until recovery, never as live stock', async () => {
  const p=testPage('xiaochan')
  const row={ uniqId:'A', name:'轻食', observedAt:confirmed, leftNumber:6, startTime:'00:00', endTime:'23:59' }
  await p.open([row])
  assert.ok(await p.tick())
  assert.equal(p.posts[1].data.localOnly,true)
  p.posts[1].reject(new Error('offline'))
  await settle()
  assert.equal(p.state.storeList.value.length,1)
  assert.equal(p.state.groupedStoreList.value[0].hasAvailable,false)
  assert.equal(p.state.canApply(p.state.storeList.value[0]),false)
  assert.equal(p.state.loadError.value,false)
  assert.equal(p.state.refreshOffline.value,true)
  assert.ok(await p.tick())
  p.posts[2].resolve(response([{...row,leftNumber:3}]))
  await settle()
  assert.equal(p.state.groupedStoreList.value[0].hasAvailable,true)
  assert.equal(p.state.refreshOffline.value,false)
  p.lifecycle.beforeUnmount()
})

test('inactive documents do not poll, old replies cannot cross session boundaries',async () => {
  const p = testPage('xiaochan')
  await p.open([{ name:'甲' }])
  p.document.hidden = true
  await p.tick()
  assert.equal(p.posts.length,1)
  p.document.hidden=false
  p.lifecycle.deactivated()
  p.lifecycle.activated()
  await settle()
  assert.equal(p.posts[1].data.localOnly,true)
  p.storage.setItem('token','account-b')
  p.posts[1].resolve(response([{name:'别的账号'}]))
  await settle()
  assert.equal(p.state.storeList.value[0].name,'甲')
  p.lifecycle.beforeUnmount()
  assert.equal(p.timers.size,0)
})

test('a historical row remains readable without a live indicator and a valid empty result is not an outage',async () => {
  const p=testPage('xiaochan')
  await p.open([{ uniqId:'A',name:'午饭',leftNumber:8,historical:true,startTime:'00:00',endTime:'23:59' }])
  assert.equal(p.state.groupedStoreList.value[0].hasAvailable,false)
  assert.equal(p.state.canApply(p.state.storeList.value[0]),false)
  assert.equal(p.state.xiaochanSourceTip.value,'')
  p.state.xiaochanSource.value='partial'
  assert.match(p.state.xiaochanSourceTip.value,/部分|未查全/)
  p.lifecycle.beforeUnmount()
})
