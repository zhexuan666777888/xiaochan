import assert from 'node:assert/strict'
import test from 'node:test'
import * as vue from 'vue'
import { homeHarness, loadSource } from './helpers.mjs'

function monitorHarness() {
  const component = loadSource('src/views/MonitorConfigView.vue', {
    imports: {
      vue: { ...vue, inject: () => ({}), onMounted() {}, onUnmounted() {} },
      'vue-router': { useRouter: () => ({}) },
      'element-plus': {},
      '../api': {},
    },
  }).default
  return component.setup({}, { expose() {} })
}

test('stack reminders default to 10 yuan on create and missing values, preserving explicit limits and free-only mode', () => {
  const state = monitorHarness()
  const stack = () => state.form.stackRebateExtNotifyConfig
  const edit = settings => state.showEditDialog({ id: 3, type: 'STACK_REBATE', stackRebateExtNotifyConfig: settings })
  assert.equal(stack().maxNetCost, 10)
  assert.equal(stack().onlyFreeMeal, false)
  edit({ maxNetCost: 5 })
  assert.equal(stack().maxNetCost, 5)
  edit({ maxNetCost: 0 })
  assert.equal(stack().maxNetCost, 0)
  edit({ onlyFreeMeal: true, maxNetCost: null })
  assert.equal(stack().maxNetCost, 10)
  assert.equal(stack().onlyFreeMeal, true)
  assert.match(state.stackReminderLabel(stack()), /仅 0 元/)
  state.showAddDialog()
  assert.equal(stack().onlyFreeMeal, false)
  assert.equal(stack().maxNetCost, 10)
  assert.match(state.stackReminderLabel({}), /≤ 10 元/)
  assert.match(state.stackReminderLabel({ maxNetCost: 0 }), /≤ 0 元/)
})

for (const page of ['home', 'monitor']) {
  test(`${page}: midnight is a valid configured start hour without a cron expression`, () => {
    const state = page === 'home' ? homeHarness().state : monitorHarness()
    const form = page === 'home' ? state.notifyConfigForm : state.form
    const rules = page === 'home' ? state.notifyConfigRules : state.formRules
    form.startHour = 0
    form.endHour = 8
    form.weeks = ['1']
    let error
    rules.cron[0].validator({}, '', value => { error = value })
    assert.equal(error, undefined)
    form.startHour = null
    rules.cron[0].validator({}, '', value => { error = value })
    assert.equal(error?.message, '未填写 cron 时，开始时间、结束时间、运行星期必须填写')
  })
}
