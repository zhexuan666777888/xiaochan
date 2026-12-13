import { ElMessage } from 'element-plus'

/**
 * 复制文本到剪贴板的统一实现。
 *
 * 此前 HomeView / PushedHistoryView / NavBar 三处各有一份 fallbackCopy，
 * 且 NavBar 复制的是推广链接却弹「门店名称已复制」。
 */
export async function copyText(text: string, successText = '已复制'): Promise<void> {
  if (navigator.clipboard) {
    try {
      await navigator.clipboard.writeText(text)
      ElMessage.success(successText)
    } catch {
      fallbackCopy(text, successText)
    }
  } else {
    fallbackCopy(text, successText)
  }
}

/** 兼容 HTTP 非安全上下文的 execCommand 降级方案 */
export function fallbackCopy(text: string, successText = '已复制'): void {
  const textarea = document.createElement('textarea')
  textarea.value = text
  textarea.style.position = 'fixed'
  textarea.style.opacity = '0'
  document.body.appendChild(textarea)
  textarea.select()
  try {
    document.execCommand('copy')
    ElMessage.success(successText)
  } catch {
    ElMessage.error('复制失败')
  } finally {
    document.body.removeChild(textarea)
  }
}

/** 复制门店名称（老入口，保持原提示文案） */
export function copyStoreName(name: string): void {
  copyText(name, '门店名称已复制')
}
