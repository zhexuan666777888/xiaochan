<script setup lang="ts">
import { ref, reactive, onMounted, onBeforeUnmount, inject } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { FormInstance } from 'element-plus'
import api from '../api'
import { captureSession } from '../session'
import { getCurrentPosition } from '@/composables/useGeolocation'

const pageSession = captureSession()
let disposed = false
onBeforeUnmount(() => { disposed = true })
const isCurrentSession = () => !disposed && pageSession.isCurrent()

// 注入认证状态
const authState = inject<{
  isAuthenticated: { value: boolean }
  setAuthenticated: () => void
  waitForAuth: () => Promise<void>
}>('authState')!

const addressList = ref<any[]>([])
const regionList = ref<{ name: string; code: string }[]>([])
const regionLoading = ref(false)

const isAdding = ref(false)
const isEditing = ref(false)
const loading = ref(false)
// 各操作独立的 loading，避免共用一个 loading 导致相互串扰
const submitLoading = ref(false)
const deleteLoading = ref(false)
// 「定位当前位置」进行中标记
const locating = ref(false)

const formRef = ref<FormInstance>()
const form = reactive({
  id: null as string | null,
  name: '',
  address: '',
  regionCode: null as string | null,
  cityCode: null as number | null,
  latitude: '' as string | null,
  longitude: '' as string | null,
  addressKeyword: '',
  selectedAddress: null as any,
})

const rules = {
  regionCode: [{ required: true, message: '请选择所在地区', trigger: 'change' }],
  // 编辑模式下沿用已有地址，不强制重新选择
  selectedAddress: [
    {
      validator: (_rule: any, _value: any, callback: (e?: Error) => void) => {
        if (isEditing.value && !form.selectedAddress && form.address) {
          callback()
          return
        }
        if (form.selectedAddress) {
          callback()
          return
        }
        callback(new Error('请选择详细地址'))
      },
      trigger: 'change',
    },
  ],
}

async function loadAddressList() {
  loading.value = true
  try {
    const response = await api.get('/api/location')
    if (response.data.success) {
      addressList.value = response.data.data || []
    } else {
      ElMessage.error(response.data.msg || '获取地址列表失败')
    }
  } catch {
    /* 错误已由拦截器统一提示 */
  } finally {
    loading.value = false
  }
}

async function searchRegion(key: string) {
  regionLoading.value = true
  try {
    const response = await api.get('/api/location/searchRegion', { key: key || '' })
    if (response.data.success) {
      regionList.value = response.data.data || []
    } else {
      regionList.value = []
    }
  } catch {
    regionList.value = []
  } finally {
    regionLoading.value = false
  }
}

function startAddAddress() {
  isAdding.value = true
  isEditing.value = false
  resetForm()
}

// 编辑地址：回填表单并复用新增表单界面（原来只置了 isEditing 但模板没有对应分支，
// 会导致两个卡片都不显示、页面变成空白）
function startEditAddress(address: any) {
  isAdding.value = true
  isEditing.value = true
  form.id = address.id
  form.name = address.name
  form.address = address.address
  form.regionCode = address.cityCode ? String(address.cityCode) : null
  form.cityCode = address.cityCode
  form.latitude = address.latitude ?? ''
  form.longitude = address.longitude ?? ''
  form.addressKeyword = ''
  form.selectedAddress = null
}

async function queryAddress(queryString: string, callback: (results: any[]) => void) {
  if (!form.cityCode || !queryString.trim()) {
    callback([])
    return
  }

  try {
    const response = await api.get('/api/location/searchAddress', {
      keyword: queryString.trim(),
      cityCode: form.cityCode,
    })
    if (response.data.success) {
      const addresses = (response.data.data || []).map((item: any) => ({
        value: item.title,
        title: item.title,
        address: item.address,
        latitude: item.latitude,
        longitude: item.longitude,
        cityCode: item.cityCode,
        province: item.province,
        city: item.city,
        district: item.district,
      }))
      callback(addresses)
    } else {
      callback([])
    }
  } catch {
    callback([])
  }
}

function cancelOperation() {
  isAdding.value = false
  isEditing.value = false
  resetForm()
}

// 定位当前位置：GPS -> 后端逆地理编码 -> 一次性填好所在地区 + 详细地址 + 坐标。
// 定位是「填表快捷方式」，失败不覆盖表单里已有的内容，只提示手动选择。
async function locateCurrentPosition() {
  if (locating.value) return
  locating.value = true
  try {
    const position = await getCurrentPosition()
    const lat = position.coords.latitude.toString()
    const lng = position.coords.longitude.toString()

    const response = await api.get('/api/location/reverseGeocode', {
      latitude: lat,
      longitude: lng,
      cityCode: form.cityCode || undefined,
    })
    if (!response.data.success || !response.data.data) {
      ElMessage.warning('没能识别当前位置，请手动选择地区和地址')
      return
    }
    const loc = response.data.data
    if (!loc.cityCode) {
      // 上游偶发不给 adcode：坐标仍可提交，但地区选择器没法自动选中，让用户补选地区
      form.latitude = loc.latitude
      form.longitude = loc.longitude
      ElMessage.warning('已定位坐标，但没能识别行政区，请手动选择所在地区')
      return
    }
    form.latitude = loc.latitude
    form.longitude = loc.longitude
    form.cityCode = loc.cityCode
    form.regionCode = String(loc.cityCode)
    ensureRegionOption(loc.cityCode, loc.province, loc.city, loc.district)
    form.selectedAddress = {
      title: loc.title,
      address: loc.address,
      cityCode: loc.cityCode,
      latitude: loc.latitude,
      longitude: loc.longitude,
      province: loc.province,
      city: loc.city,
      district: loc.district,
    }
    form.addressKeyword = loc.title || ''
    ElMessage.success(`已定位：${loc.title || loc.address}`)
  } catch (e: any) {
    const code = e?.code ?? e?.PERMISSION_DENIED
    if (code === 1) {
      // HTTP 站点下 Chrome/Edge 会不经询问直接拒绝定位，改设置也没用，引导手动选择
      ElMessage.warning('浏览器定位被拒绝（HTTP 站点下部分浏览器不支持定位），请手动选择地区和地址')
    } else if (code === 3) {
      ElMessage.warning('定位超时，请到开阔处或检查网络后重试')
    } else {
      ElMessage.warning('定位失败，请手动选择地区和地址')
    }
  } finally {
    locating.value = false
  }
}

function resetForm() {
  isEditing.value = false
  form.id = null
  form.name = ''
  form.address = ''
  form.regionCode = null
  form.cityCode = null
  form.latitude = ''
  form.longitude = ''
  form.addressKeyword = ''
  form.selectedAddress = null
  formRef.value?.resetFields()
}

function handleRegionChange(code: string) {
  if (code) {
    form.cityCode = parseInt(code)
  } else {
    form.cityCode = null
    form.selectedAddress = null
    form.addressKeyword = ''
  }
  // 地区一变，原来的详细地址坐标就失效了，必须清掉避免提交到错误坐标
  form.latitude = ''
  form.longitude = ''
}

function handleRegionVisibleChange(visible: boolean) {
  if (visible && regionList.value.length === 0) {
    searchRegion('')
  }
}

function handleAddressSelect(item: any) {
  form.selectedAddress = item
  form.latitude = item.latitude ?? ''
  form.longitude = item.longitude ?? ''
  // 选中地址若属于其他城市，同步地区选择器，避免「城市码与坐标不一致」
  if (item.cityCode && item.cityCode !== form.cityCode) {
    form.cityCode = item.cityCode
    form.regionCode = String(item.cityCode)
    ensureRegionOption(item.cityCode, item.province, item.city, item.district)
  }
}

// 把选中地址所属的行政区补进选项列表，否则下拉框显示不出对应名称
function ensureRegionOption(code: number, province?: string, city?: string, district?: string) {
  if (regionList.value.some((r) => String(r.code) === String(code))) return
  const label = [province, city, district].filter(Boolean).join(' ')
  if (label) {
    regionList.value = [{ name: label, code: String(code) }, ...regionList.value]
  }
}

// 详细地址在编辑回填时为 null，此时沿用原有地址，不能直接取 .title 否则会抛异常
function resolveSubmitData() {
  const picked = form.selectedAddress
  if (picked) {
    const rawName = (picked.title || picked.address || form.name || '我的地址').trim()
    const rawAddress = (picked.address || picked.title || form.address || rawName).trim()
    return {
      name: rawName || '我的地址',
      address: rawAddress || rawName || '详细地址',
      cityCode: picked.cityCode ?? form.cityCode,
      latitude: picked.latitude ? String(picked.latitude) : '',
      longitude: picked.longitude ? String(picked.longitude) : '',
    }
  }
  const rawName = (form.name || form.address || '我的地址').trim()
  const rawAddress = (form.address || form.name || rawName).trim()
  return {
    name: rawName || '我的地址',
    address: rawAddress || rawName || '详细地址',
    cityCode: form.cityCode,
    latitude: form.latitude ? String(form.latitude) : '',
    longitude: form.longitude ? String(form.longitude) : '',
  }
}

async function submitForm() {
  if (!isCurrentSession()) return
  formRef.value?.validate(async (valid: boolean) => {
    if (!valid || !isCurrentSession()) return

    // 编辑模式下若未重新选择详细地址，跳过 selectedAddress 校验，沿用原值
    if (!form.selectedAddress && !form.address) {
      ElMessage.warning('请选择详细地址')
      return
    }

    const submitData = resolveSubmitData()

    // 后端 longitude / cityCode 是必填（DB 里 longitude NOT NULL），
    // 缺失时后端只会返回含糊的「服务器异常」，这里提前给出明确提示
    if (!submitData.cityCode) {
      ElMessage.warning('缺少城市编码，请重新选择所在地区')
      return
    }
    if (!submitData.longitude || !submitData.latitude) {
      ElMessage.warning('该地址缺少经纬度信息，请重新搜索并选择详细地址')
      return
    }

    submitLoading.value = true
    try {
      // 编辑走 PUT /api/location/{id}，新增走 POST /api/location
      const requestConfig = { headers: { token: pageSession.token } }
      const response = isEditing.value && form.id
        ? await api.put(`/api/location/${form.id}`, submitData, requestConfig)
        : await api.post('/api/location', submitData, requestConfig)
      if (!isCurrentSession()) return
      if (response.data.success) {
        ElMessage.success(isEditing.value ? '地址修改成功' : '地址新增成功')
        await loadAddressList()
        isAdding.value = false
        isEditing.value = false
        resetForm()
      } else {
        ElMessage.error(response.data.msg || (isEditing.value ? '地址修改失败' : '地址新增失败'))
      }
    } catch (e: any) {
      if (!isCurrentSession()) return
      if (!e?.message || e.message === 'Network Error') {
        ElMessage.error(
          isEditing.value ? '修改地址失败，请检查网络连接' : '新增地址失败，请检查网络连接',
        )
      }
    } finally {
      submitLoading.value = false
    }
  })
}


function deleteAddress(id: string, index: number) {
  ElMessageBox.confirm('确定要删除这个地址吗？', '提示', {
    confirmButtonText: '确定',
    cancelButtonText: '取消',
    type: 'warning',
  })
    .then(async () => {
      deleteLoading.value = true
      try {
        const response = await api.delete(`/api/location/${id}`)
        if (response.data.success) {
          ElMessage.success('地址删除成功')
          await loadAddressList()
        } else {
          ElMessage.error(response.data.msg || '地址删除失败')
        }
      } catch {
        /* 错误已由拦截器统一提示 */
      } finally {
        deleteLoading.value = false
      }
    })
    .catch(() => {
      ElMessage.info('已取消删除')
    })
}

onMounted(async () => {
  // 等待认证完成
  await authState?.waitForAuth()
  loadAddressList()
  searchRegion('')
})
</script>

<template>
  <div>
    <!-- Address list -->
    <el-card
      v-if="!isAdding && !isEditing"
      class="address-list-card mt-4"
      v-loading="loading"
    >
      <template #header>
        <div class="card-header">
          <span>已保存的地址</span>
          <el-button class="add-address-btn" @click="startAddAddress" :disabled="loading">
            新增地址
          </el-button>
        </div>
      </template>

      <div v-if="addressList.length === 0" class="empty-state">
        <el-empty description="暂无保存的地址">
          <el-button class="add-address-btn" @click="startAddAddress"> 新增第一个地址 </el-button>
        </el-empty>
      </div>

      <div v-else class="address-grid mt-4">
        <el-card
          v-for="(address, index) in addressList"
          :key="address.id"
          class="address-card"
          :style="{ animationDelay: index * 0.1 + 's' }"
        >
          <div>
            <div class="address-header">
              <div class="address-name">{{ address.name }}</div>
            </div>

            <p class="address-main">{{ address.address }}</p>

            <div class="operation-buttons">
              <el-button
                class="edit-btn"
                @click="startEditAddress(address)"
                :disabled="loading || deleteLoading"
              >
                编辑
              </el-button>
              <el-button
                class="delete-btn"
                @click="deleteAddress(address.id, index)"
                :disabled="loading || deleteLoading"
              >
                删除
              </el-button>
            </div>
          </div>
        </el-card>
      </div>
    </el-card>

    <!-- Add address form -->
    <el-card
      v-if="isAdding"
      class="address-form-card mt-4"
    >
      <template #header>
        <div class="card-header">
          <span>{{ isEditing ? '编辑地址' : '新增地址' }}</span>
          <div class="header-actions">
            <el-button
              class="locate-btn"
              size="small"
              :loading="locating"
              @click="locateCurrentPosition"
            >
              定位当前位置
            </el-button>
            <el-button type="primary" link @click="cancelOperation"> 取消 </el-button>
          </div>
        </div>
      </template>

      <el-form :model="form" ref="formRef" :rules="rules" label-width="100px" class="mt-4">
        <el-form-item label="所在地区" prop="regionCode">
          <el-select
            v-model="form.regionCode"
            filterable
            remote
            :remote-method="searchRegion"
            :loading="regionLoading"
            placeholder="请输入关键字搜索地区"
            clearable
            @change="handleRegionChange"
            @visible-change="handleRegionVisibleChange"
            style="width: 100%"
          >
            <el-option
              v-for="item in regionList"
              :key="item.code"
              :label="item.name"
              :value="item.code"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="详细地址" prop="selectedAddress">
          <el-autocomplete
            v-model="form.addressKeyword"
            :fetch-suggestions="queryAddress"
            :disabled="!form.cityCode"
            :placeholder="!form.cityCode ? '请先选择上方的【所在地区】，再搜索详细地址' : (isEditing && form.address ? `当前：${form.address}（不修改可留空）` : '请输入详细地址，如小区、写字楼、商圈')"
            @select="handleAddressSelect"
            value-key="value"
            clearable
            style="width: 100%"
          >
            <template #default="{ item }">
              <div style="line-height: 1.5">
                <div style="font-weight: 500; color: #333">{{ item.title }}</div>
                <div style="font-size: 12px; color: #666; margin-top: 2px">
                  {{ item.address }}
                </div>
              </div>
            </template>
          </el-autocomplete>

          <div v-if="form.selectedAddress" class="selected-address">
            <p class="title">{{ form.selectedAddress.title }}</p>
            <p class="detail">{{ form.selectedAddress.address }}</p>
          </div>
          <div v-else-if="isEditing && form.address" class="selected-address">
            <p class="title">{{ form.name }}</p>
            <p class="detail">{{ form.address }}（原有地址，重新搜索可修改）</p>
          </div>
        </el-form-item>

     


        <div class="form-actions">
          <el-button @click="cancelOperation" :disabled="submitLoading">取消</el-button>
          <el-button type="primary" @click="submitForm" :loading="submitLoading">
            {{ isEditing ? '保存修改' : '确定' }}
          </el-button>
        </div>
      </el-form>
    </el-card>

  </div>
</template>

<style lang="scss" scoped>
// ============================================
// Card containers
// ============================================
.address-list-card,
.address-form-card {
  border-radius: 12px;
  border: none;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.05);
}

// ============================================
// Card header
// ============================================
.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;

  span {
    font-size: 16px;
    font-weight: 600;
    color: #333;
  }
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

// 表单页签里的定位按钮：小号、浅蓝底，与「取消」并排放在卡片头部
.locate-btn {
  background-color: #eaf3ff !important;
  color: #0066cc !important;
  border-color: #b4d7ff !important;
}

// ============================================
// Grid layout
// ============================================
.address-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(350px, 1fr));
  gap: 20px;
}

// ============================================
// Card styles
// ============================================
.address-card {
  transition: all 0.3s cubic-bezier(0.25, 0.8, 0.25, 1);
  border-radius: 12px;
  border: none;
  overflow: hidden;
  animation: fadeIn 0.5s ease forwards;

  &:hover {
    box-shadow: 0 10px 20px rgba(0, 0, 0, 0.08), 0 6px 6px rgba(0, 0, 0, 0.05);
    transform: translateY(-4px);
  }
}

.address-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  align-items: flex-start;
  margin-bottom: 12px;
}

.address-name {
  font-size: 16px;
  font-weight: 600;
  color: #333;
  display: flex;
  align-items: center;
  gap: 8px;
}

.address-main {
  color: #666;
  line-height: 1.6;
  margin-bottom: 10px;
}

// ============================================
// Buttons
// ============================================
.operation-buttons {
  display: flex;
  gap: 8px;
  justify-content: flex-end;
  align-items: center;
  margin-top: 15px;
}

.edit-btn {
  background-color: #eaf3ff !important;
  color: #0066cc !important;
  border-color: #b4d7ff !important;

  &:hover {
    background-color: #d8eaff !important;
    transform: translateY(-2px);
  }
}

.delete-btn {
  background-color: #fff2f0 !important;
  color: #ff4d4f !important;
  border-color: #ffccc7 !important;
  padding: 8px 20px !important;
  font-size: 14px !important;

  &:hover {
    background-color: #fff1f0 !important;
    transform: translateY(-2px);
  }
}

.add-address-btn {
  background: linear-gradient(180deg, #007aff 0%, #0062cc 100%) !important;
  color: #fff !important;
  border: 1px solid rgba(255, 255, 255, 0.35) !important;
  box-shadow:
    0 6px 14px -3px rgba(0, 122, 255, 0.38),
    inset 0 1px 0 rgba(255, 255, 255, 0.42) !important;
  border-radius: 10px !important;

  &:hover {
    background: linear-gradient(180deg, #0071e3 0%, #0058b8 100%) !important;
    transform: translateY(-1px);
  }
}

// ============================================
// Empty state
// ============================================
.empty-state {
  text-align: center;
  padding: 40px 20px;
  background: rgba(255, 255, 255, 0.45);
  border: 1px solid rgba(255, 255, 255, 0.78);
  border-radius: 14px;
  margin-top: 20px;
}

// ============================================
// Selected address preview
// ============================================
.selected-address {
  margin-top: 10px;
  padding: 12px 15px;
  background: rgba(255, 255, 255, 0.56);
  border: 1px solid rgba(255, 255, 255, 0.82);
  border-radius: 10px;
  border-left: 3px solid #36b37e;

  .title {
    font-weight: 500;
    margin-bottom: 5px;
    color: #333;
  }

  .detail {
    font-size: 13px;
    color: #666;
  }
}

// ============================================
// Form actions
// ============================================
.form-actions {
  display: flex;
  justify-content: flex-end;
  align-items: center;
  gap: 10px;
  margin-top: 20px;
  padding-top: 15px;
  border-top: 1px solid #f0f0f0;
}

// ============================================
// Utility
// ============================================
.mt-4 {
  margin-top: 16px;
}

// ============================================
// Responsive
// ============================================
@media screen and (max-width: 768px) {
  .address-list-card,
  .address-form-card {
    border-radius: 10px;

    :deep(.el-card__header) {
      padding: 14px 16px;
    }

    :deep(.el-card__body) {
      padding: 14px 16px;
    }
  }

  .card-header {
    span {
      font-size: 15px;
    }
  }

  .address-grid {
    grid-template-columns: 1fr;
    gap: 12px;
  }

  .address-card {
    :deep(.el-card__body) {
      padding: 14px;
    }
  }

  .address-name {
    font-size: 15px;
  }

  .address-main {
    font-size: 13px;
    margin-bottom: 8px;
  }

  .operation-buttons {
    flex-direction: row;
    justify-content: flex-end;
    gap: 8px;
    margin-top: 10px;

    .el-button {
      width: auto;
      min-width: 60px;
    }
  }

  // Form mobile adaptation
  :deep(.el-form) {
    .el-form-item {
      flex-direction: column;
      align-items: stretch;

      .el-form-item__label {
        text-align: left;
        padding-bottom: 4px;
        width: auto !important;
      }

      .el-form-item__content {
        margin-left: 0 !important;
      }
    }
  }

  .form-actions {
    flex-direction: column;
    gap: 8px;
    padding-top: 12px;

    .el-button {
      width: 100%;
    }
  }

  .selected-address {
    padding: 10px 12px;

    .title {
      font-size: 14px;
    }

    .detail {
      font-size: 12px;
    }
  }

  .empty-state {
    padding: 30px 16px;
  }
}

// ============================================
// Animations
// ============================================
@keyframes fadeIn {
  from {
    opacity: 0;
    transform: translateY(10px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}
</style>
