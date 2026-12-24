/** 后端 LocalDateTime 序列化为 2026-10-27T12:10:10，页面统一显示到分钟 */
export function formatDateTime(value) {
  if (!value) return '-'
  const text = String(value)
  return text.includes('T') ? text.replace('T', ' ').slice(0, 16) : text
}
