/**
 * 平台 / 门店类型的统一文案映射。
 *
 * 此前 HomeView / PushedHistoryView / NotifyHistoryView 各抄了一份且已经分叉
 * （同一个 XC_MTSJ 一处译「小蚕赏金」一处译「美团赏金」），统一到这里维护。
 */
export function getPlatformName(type: number | null | undefined): string {
  const platforms: Record<number, string> = {
    1: '美团',
    2: '饿了么',
    3: '京东',
    4: '淘宝闪购',
    5: '美团闪购',
  }
  return platforms[type ?? -1] || '未知'
}

export function getPlatformClass(type: number | null | undefined): string {
  const classes: Record<number, string> = {
    1: 'platform-tag platform-meituan',
    2: 'platform-tag platform-eleme',
    3: 'platform-tag platform-jd',
    4: 'platform-tag platform-taobao',
    5: 'platform-tag platform-shangou',
  }
  return classes[type ?? -1] || ''
}

export function getStoreTypeName(storeType: string | null | undefined): string {
  if (storeType === 'XC_MTSJ') return '小蚕赏金'
  if (storeType === 'XC_MANJIAN') return '小蚕满减'
  if (storeType === 'WM_MANJIAN') return '歪麦满减'
  if (storeType === 'WM_MTSJ') return '歪麦赏金'
  if (storeType === 'XX_MTSJ') return '晓晓返利'
  if (storeType === 'XX_MANJIAN') return '晓晓满减'
  return storeType || ''
}
