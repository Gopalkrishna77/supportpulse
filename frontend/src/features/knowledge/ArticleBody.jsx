/**
 * Shows an article's text with its light formatting: ## headings, - and 1. lists, **bold** and
 * [links](https://…). It builds React elements, never HTML, so nothing written in an article can
 * run as code. Only web links become links.
 */
export function ArticleBody({ text }) {
  return (
    <div className="space-y-4 leading-relaxed break-words">
      {blocks(text).map((b, i) => {
        if (b.type === 'h2') {
          return (
            <h2 key={i} className="pt-2 text-lg font-semibold">
              {inline(b.lines[0])}
            </h2>
          )
        }
        if (b.type === 'ol' || b.type === 'ul') {
          const List = b.type
          return (
            <List key={i} className={`space-y-1.5 pl-6 ${b.type === 'ol' ? 'list-decimal' : 'list-disc'}`}>
              {b.lines.map((l, j) => (
                <li key={j}>{inline(l)}</li>
              ))}
            </List>
          )
        }
        return (
          <p key={i} className="whitespace-pre-line">
            {inline(b.lines.join('\n'))}
          </p>
        )
      })}
    </div>
  )
}

/** Splits the text into headings, lists and paragraphs. */
export function blocks(text) {
  const out = []
  let last = null
  for (const line of text.replace(/\r\n/g, '\n').split('\n')) {
    const [type, content] = line.trim() === '' ? [null, ''] : classify(line.trim())
    if (type === null) {
      last = null
    } else if (last?.type === type && type !== 'h2') {
      last.lines.push(content)
    } else {
      last = { type, lines: [content] }
      out.push(last)
    }
  }
  return out
}

function classify(line) {
  let m = /^#{2,3}\s+(.+)$/.exec(line)
  if (m) return ['h2', m[1]]
  m = /^[-*]\s+(.+)$/.exec(line)
  if (m) return ['ul', m[1]]
  m = /^\d+[.)]\s+(.+)$/.exec(line)
  if (m) return ['ol', m[1]]
  return ['p', line]
}

function inline(text) {
  return text.split(/(\*\*[^*]+\*\*|\[[^\]]+\]\(https?:\/\/[^)\s]+\))/g).map((part, i) => {
    const bold = /^\*\*([^*]+)\*\*$/.exec(part)
    if (bold) return <strong key={i}>{bold[1]}</strong>
    const link = /^\[([^\]]+)\]\((https?:\/\/[^)\s]+)\)$/.exec(part)
    if (link) {
      return (
        <a key={i} href={link[2]} target="_blank" rel="noreferrer" className="text-brand underline">
          {link[1]}
        </a>
      )
    }
    return part
  })
}
