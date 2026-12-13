/**
 * 浏览器定位 Promise 封装：geolocation 回调风格转 async/await，
 * 错误原样抛出（e.code: 1=权限拒绝 2=不可用 3=超时），由视图层映射成用户能懂的话。
 *
 * 坐标口径说明：浏览器 geolocation 返回 WGS-84，国内地图系（腾讯/高德）用 GCJ-02，
 * 城区偏差通常几十米。本项目全链路（含旧的启动静默定位）都是直传坐标不做纠偏，
 * 新功能保持同一口径，不做 WGS→GCJ 转换。
 */
export function getCurrentPosition(opts?: PositionOptions): Promise<GeolocationPosition> {
  return new Promise((resolve, reject) => {
    if (!('geolocation' in navigator)) {
      reject(new Error('当前浏览器不支持定位'))
      return
    }
    navigator.geolocation.getCurrentPosition(
      resolve,
      reject,
      {
        enableHighAccuracy: true,
        timeout: 10000,
        maximumAge: 30000,
        ...opts,
      },
    )
  })
}
