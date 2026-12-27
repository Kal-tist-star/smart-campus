/** 由后端 CurrentSemester 唯一配置源提供，禁止静默使用可能过期的默认学期。 */
export let CURRENT_SEMESTER = ''
export let SEMESTER_LABEL = '学期待核实'
export let SEMESTER_OPTIONS = []

export function applySemester(value) {
  const match = /^(\d{4})-(\d{4})-([12])$/.exec(value ?? '')
  if (!match || Number(match[2]) !== Number(match[1]) + 1) throw new Error('学期配置无效')
  CURRENT_SEMESTER = value
  SEMESTER_LABEL = match[1] + '–' + match[2] + ' 学年 · 第' + (match[3] === '1' ? '一' : '二') + '学期'
  let start = Number(match[1]), term = Number(match[3])
  SEMESTER_OPTIONS = Array.from({ length: 3 }, (_, i) => {
    const semester = start + '-' + (start + 1) + '-' + term
    if (term === 2) term = 1
    else { start--; term = 2 }
    return { value: semester, label: semester + (i === 0 ? ' 当前' : ' 历史') }
  })
}

export async function loadSemester() {
  const controller = new AbortController()
  const timeout = setTimeout(() => controller.abort(), 8000)
  try {
    const response = await fetch('/api/config/semester', { cache: 'no-store', signal: controller.signal })
    if (!response.ok) throw new Error('学期配置服务不可用')
    const result = await response.json()
    if (result.code !== 200) throw new Error('学期配置服务不可用')
    applySemester(result.data?.semester)
  } finally {
    clearTimeout(timeout)
  }
}
