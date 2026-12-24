const weekdays = '一二三四五六日'

export function mondayOf(value) {
  const d=new Date(value)
  d.setDate(d.getDate()+1-(d.getDay() || 7))
  return d.toLocaleDateString('sv-SE')
}

export function actualPeriod(x) {
  const [start,end=start]=x.section.split('-').map(Number)
  return { day:new Date(x.date+'T12:00:00').getDay() || 7, start,end,
    course:{...x,id:x.courseId,classroom:x.campus+' · '+x.room} }
}

/** 与服务端 ScheduleUtils 对齐，一门课可包含多个“周X第N-M节”。 */
export function parseSchedule(value) {
  const result = []
  const pattern = /周([一二三四五六日天])(?:第)?(\d+)(?:\s*-\s*(\d+))?节/g
  for (const match of String(value || '').matchAll(pattern)) {
    const day = match[1] === '天' ? 7 : weekdays.indexOf(match[1]) + 1
    const start = Number(match[2])
    const end = Number(match[3] || match[2])
    if (start > 0 && end >= start) result.push({ day, start, end })
  }
  return result
}

export function scheduleConflict(a, b) {
  if (!a?.trim() || !b?.trim()) return false
  if (a === b) return true
  const right = parseSchedule(b)
  return parseSchedule(a).some(x => right.some(y =>
    x.day === y.day && x.start <= y.end && y.start <= x.end))
}

/** 兼容只保存上课时间文本的旧课程，以及同一门课的多个上课时段。 */
export function coursePeriods(course) {
  const periods = parseSchedule(course.scheduleTime)
  const day = Number(course.weekday)
  const start = Number(course.sectionStart)
  const end = Number(course.sectionEnd || start)
  if (day >= 1 && day <= 7 && start > 0 && end >= start) {
    if (periods.length <= 1) return [{ day, start, end }]
    if (!periods.some(p => p.day === day && p.start === start && p.end === end)) {
      periods.push({ day, start, end })
    }
  }
  return periods
}

export function sectionRange(start, end) {
  return start === end ? String(start) : start + '-' + end
}

/** 在有课程起止的位置拆行，相邻但不重叠的单节课各占一行。 */
export function scheduleSlots(periods, lastSection = 10) {
  const cuts = new Set([1, 3, 5, 7, 9, lastSection + 1])
  for (const { start, end } of periods) {
    cuts.add(start)
    cuts.add(end + 1)
  }
  const boundaries = [...cuts].sort((a, b) => a - b)
  return boundaries.slice(0, -1).map((start, index) => {
    const end = boundaries[index + 1] - 1
    return { start, end, label: sectionRange(start, end) + '节' }
  })
}
