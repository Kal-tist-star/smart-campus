// 轻量 markdown：**粗体**、`代码`、表格、换行（手写而非引库，避免新增依赖）
export function renderInline(s) {
  return s.replace(/\*\*(.+?)\*\*/g, '<b>$1</b>').replace(/`([^`]+)`/g, '<code>$1</code>')
}

export function renderText(text) {
  if (!text) return ''
  const escaped = text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
  const lines = escaped.split('\n')
  const isRow = (s) => /^\s*\|.*\|\s*$/.test(s)
  const isDivider = (s) => /^\s*\|[\s:|-]+\|\s*$/.test(s) && s.includes('-')
  const cells = (s) => s.trim().replace(/^\|/, '').replace(/\|$/, '').split('|').map((c) => c.trim())

  const blocks = []
  let buf = []
  const flush = () => {
    if (buf.length) { blocks.push(buf.map(renderInline).join('<br/>')); buf = [] }
  }
  for (let i = 0; i < lines.length; i++) {
    if (isRow(lines[i]) && i + 1 < lines.length && isDivider(lines[i + 1])) {
      const head = cells(lines[i])
      i += 2
      const body = []
      while (i < lines.length && isRow(lines[i])) { body.push(cells(lines[i])); i++ }
      i--
      flush()
      let html = '<div class="md-table"><table><thead><tr>' +
        head.map((c) => `<th>${renderInline(c)}</th>`).join('') + '</tr></thead><tbody>'
      for (const row of body) {
        html += '<tr>' + head.map((_, k) => `<td>${renderInline(row[k] || '')}</td>`).join('') + '</tr>'
      }
      blocks.push(html + '</tbody></table></div>')
      continue
    }
    buf.push(lines[i])
  }
  flush()
  return blocks.join('<br/>')
}
