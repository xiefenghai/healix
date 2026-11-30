/**
 * 助手气泡轻量 Markdown：只处理加粗 / 无序与有序列表 / 段落。
 * 先转义再渲染，避免 v-html XSS；不引入 markdown-it 依赖。
 */

export interface AssistantMdBlock {
  type: 'p' | 'ul' | 'ol' | 'facts'
  /** 已转义并可含 <strong> 的 HTML 行 */
  lines: string[]
  /** facts 块标题（已转义） */
  title?: string
}

const FACT_HEAD = /^(关键事实|关键数据|记录摘要|数据摘要)[:：]?\s*$/u

function escapeHtml(s: string): string {
  return s
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
}

/** **加粗** → <strong>；不解析嵌套或未闭合 */
function inlineMd(escaped: string): string {
  return escaped.replace(/\*\*(.+?)\*\*/g, '<strong>$1</strong>')
}

function isUl(line: string): boolean {
  // 兼容模型输出「-最近一次…」（短横后无空格）
  return /^[-*•](\s+\S|\S)/.test(line)
}

function isOl(line: string): boolean {
  return /^\d+[.)、]\s*\S/.test(line)
}

function stripListMark(line: string): string {
  return line.replace(/^[-*•]\s*/, '').replace(/^\d+[.)、]\s*/, '')
}

/**
 * 将助手正文拆成可渲染块；「关键事实」等段落收成 facts 卡。
 */
export function parseAssistantMarkdown(raw: string): AssistantMdBlock[] {
  const text = (raw || '').replace(/\r\n/g, '\n').trim()
  if (!text) return []

  const lines = text.split('\n')
  const blocks: AssistantMdBlock[] = []
  let i = 0

  const pushPara = (buf: string[]) => {
    const joined = buf.join('\n').trim()
    if (!joined) return
    blocks.push({ type: 'p', lines: [inlineMd(escapeHtml(joined).replace(/\n/g, '<br>'))] })
  }

  while (i < lines.length) {
    const rawLine = lines[i] ?? ''
    const line = rawLine.trimEnd()
    const trimmed = line.trim()

    if (!trimmed) {
      i += 1
      continue
    }

    if (FACT_HEAD.test(trimmed)) {
      const title = escapeHtml(trimmed.replace(/[:：]\s*$/, ''))
      i += 1
      const items: string[] = []
      while (i < lines.length) {
        const t = (lines[i] ?? '').trim()
        if (!t) break
        if (FACT_HEAD.test(t)) break
        // 下一段像「几点说明 / 建议」等非列表标题则结束 facts
        if (!isUl(t) && !isOl(t) && /[:：]$/.test(t) && t.length <= 12) break
        if (isUl(t) || isOl(t)) {
          items.push(inlineMd(escapeHtml(stripListMark(t))))
          i += 1
          continue
        }
        // 普通行也并入 facts 条目
        items.push(inlineMd(escapeHtml(t)))
        i += 1
      }
      if (items.length) blocks.push({ type: 'facts', title, lines: items })
      else blocks.push({ type: 'p', lines: [inlineMd(title)] })
      continue
    }

    if (isUl(trimmed) || isOl(trimmed)) {
      const ordered = isOl(trimmed)
      const items: string[] = []
      while (i < lines.length) {
        const t = (lines[i] ?? '').trim()
        if (!t) break
        if (ordered ? !isOl(t) : !isUl(t)) break
        items.push(inlineMd(escapeHtml(stripListMark(t))))
        i += 1
      }
      blocks.push({ type: ordered ? 'ol' : 'ul', lines: items })
      continue
    }

    const buf: string[] = [trimmed]
    i += 1
    while (i < lines.length) {
      const t = (lines[i] ?? '').trim()
      if (!t) break
      if (isUl(t) || isOl(t) || FACT_HEAD.test(t)) break
      buf.push(t)
      i += 1
    }
    pushPara(buf)
  }

  return blocks
}
