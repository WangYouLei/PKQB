import katex from 'katex'

type MathPart =
  | { text: string; html?: never; display?: never }
  | { text?: never; html: string; display: boolean }

// Prefer explicit TeX delimiters. Bare radicals also occur in already saved questions.
const mathStart = /(?<!\\)(?:\$\$([\s\S]+?)\$\$|\\\[([\s\S]+?)\\\]|\\\(([\s\S]+?)\\\)|(?<!\$)\$(?![\s$])((?:\\[^\r\n]|[^\\$\r\n])+?)(?<!\s)\$(?![\d$])|\\(?:sqrt|[dt]?frac)(?![a-zA-Z])|[√∛∜])/g

function groupEnd(text: string, start: number, open: string, close: string) {
  if (text[start] !== open) return -1
  let depth = 1
  for (let i = start + 1; i < text.length; i++) {
    if (text[i] === '\\') i++
    else if (text[i] === open) depth++
    else if (text[i] === close && --depth === 0) return i + 1
  }
  return -1
}

function skipSpace(text: string, index: number) {
  while (/[ \t]/.test(text[index] ?? '')) index++
  return index
}

function legacyRadical(text: string, start: number) {
  const arg = skipSpace(text, start)
  const open = text[arg]
  if (open === '(' || open === '（') {
    const end = groupEnd(text, arg, open, open === '(' ? ')' : '）')
    if (end !== -1) return { end, body: text.slice(arg + 1, end - 1) }
    return undefined
  }
  // Don't guess the scope across operators, punctuation, or following prose.
  const body = /^[0-9]+(?:[.．][0-9]+)?|^[a-zA-Z]+|^[α-ωΑ-Ω]/.exec(text.slice(arg))?.[0]
  if (body) return { end: arg + body.length, body }
}

export function splitQuestionMath(text: string): MathPart[] {
  const parts: MathPart[] = []
  let cursor = 0
  const matches = new RegExp(mathStart)
  for (let match; (match = matches.exec(text));) {
    const [raw, dollarBlock, bracketBlock, parenInline, dollarInline] = match
    const display = dollarBlock !== undefined || bracketBlock !== undefined
    let tex = dollarBlock ?? bracketBlock ?? parenInline ?? dollarInline
    let end = matches.lastIndex
    if (tex === undefined && raw.startsWith('\\')) {
      let arg = skipSpace(text, end)
      if (raw === '\\sqrt' && text[arg] === '[') {
        const indexEnd = groupEnd(text, arg, '[', ']')
        if (indexEnd === -1) continue
        arg = skipSpace(text, indexEnd)
      }
      const firstEnd = groupEnd(text, arg, '{', '}')
      if (firstEnd === -1) continue
      end = raw === '\\sqrt' ? firstEnd : groupEnd(text, skipSpace(text, firstEnd), '{', '}')
      if (end === -1) continue
      tex = text.slice(match.index, end)
    } else if (tex === undefined) {
      const radical = legacyRadical(text, end)
      if (!radical) continue
      const index = raw === '∛' ? '[3]' : raw === '∜' ? '[4]' : ''
      tex = `\\sqrt${index}{${radical.body.replace(/．/g, '.')}}`
      end = radical.end
    }
    matches.lastIndex = end
    if (match.index > cursor) parts.push({ text: text.slice(cursor, match.index) })
    if (!tex.trim()) {
      parts.push({ text: text.slice(match.index, end) })
      cursor = end
      continue
    }
    try {
      const html = katex.renderToString(tex, {
        displayMode: display,
        trust: false,
        strict: 'error',
        maxExpand: 100,
        maxSize: 50,
      })
      parts.push({ html, display })
    } catch {
      parts.push({ text: text.slice(match.index, end) })
    }
    cursor = end
  }
  if (cursor < text.length) parts.push({ text: text.slice(cursor) })
  return parts
}

export function optionDisplayText(text: string, index: number) {
  const prefix = /^\s*([A-Z])[.．、:：)）]\s*/i.exec(text)
  return prefix?.[1].toUpperCase() === String.fromCharCode(65 + index)
    ? text.slice(prefix[0].length)
    : text
}
