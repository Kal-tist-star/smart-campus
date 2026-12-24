/** 当前学期：与后端 app.current-semester 保持一致 */
export const CURRENT_SEMESTER = '2026-2027-1'

const [startYear, endYear, term] = CURRENT_SEMESTER.split('-')
export const SEMESTER_LABEL = `${startYear}–${endYear} 学年 · 第${term === '1' ? '一' : '二'}学期`
