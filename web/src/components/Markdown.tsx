import { ReactNode, useState } from 'react';
import { call } from '../bridge';
import { Icon } from './Icons';

/**
 * Safe markdown renderer (no HTML injection): headings, lists, quotes, tables, rules,
 * fenced code with copy, and inline bold/italic/code/links.
 */
export function Markdown({ text }: { text: string }) {
  return <div className="md">{blocks(text)}</div>;
}

type Block =
  | { t: 'code'; lang: string; body: string }
  | { t: 'h'; level: number; text: string }
  | { t: 'ul' | 'ol'; items: string[]; start: number }
  | { t: 'quote'; text: string }
  | { t: 'table'; head: string[]; rows: string[][] }
  | { t: 'hr' }
  | { t: 'p'; text: string };

function parse(src: string): Block[] {
  const lines = src.replace(/\r\n?/g, '\n').split('\n');
  const out: Block[] = [];
  let i = 0;
  const isTableSep = (l: string) => /^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?\s*$/.test(l);
  const cells = (l: string) => l.trim().replace(/^\||\|$/g, '').split('|').map((c) => c.trim());

  while (i < lines.length) {
    const line = lines[i];
    const fence = line.match(/^\s*```\s*([\w+#.-]*)\s*$/);
    if (fence) {
      const body: string[] = [];
      i++;
      while (i < lines.length && !/^\s*```\s*$/.test(lines[i])) body.push(lines[i++]);
      i++;
      out.push({ t: 'code', lang: fence[1], body: body.join('\n') });
      continue;
    }
    if (!line.trim()) { i++; continue; }
    const h = line.match(/^(#{1,4})\s+(.*)$/);
    if (h) { out.push({ t: 'h', level: h[1].length, text: h[2] }); i++; continue; }
    if (/^\s*([-*_])(\s*\1){2,}\s*$/.test(line)) { out.push({ t: 'hr' }); i++; continue; }
    if (line.includes('|') && i + 1 < lines.length && isTableSep(lines[i + 1])) {
      const head = cells(line);
      const rows: string[][] = [];
      i += 2;
      while (i < lines.length && lines[i].includes('|') && lines[i].trim()) rows.push(cells(lines[i++]));
      out.push({ t: 'table', head, rows });
      continue;
    }
    if (/^\s*>/.test(line)) {
      const quote: string[] = [];
      while (i < lines.length && /^\s*>/.test(lines[i])) quote.push(lines[i++].replace(/^\s*>\s?/, ''));
      out.push({ t: 'quote', text: quote.join('\n') });
      continue;
    }
    const bullet = /^\s*[-*•+]\s+(.*)$/;
    const numbered = /^\s*(\d+)[.)]\s+(.*)$/;
    if (bullet.test(line) || numbered.test(line)) {
      const ordered = numbered.test(line);
      const re = ordered ? numbered : bullet;
      const items: string[] = [];
      const start = ordered ? Number(line.match(numbered)![1]) : 1;
      while (i < lines.length) {
        const m = lines[i].match(re);
        if (m) { items.push(ordered ? m[2] : m[1]); i++; continue; }
        // Indented continuation lines belong to the previous item.
        if (items.length && /^\s{2,}\S/.test(lines[i])) { items[items.length - 1] += '\n' + lines[i].trim(); i++; continue; }
        break;
      }
      out.push({ t: ordered ? 'ol' : 'ul', items, start });
      continue;
    }
    const para: string[] = [];
    while (
      i < lines.length && lines[i].trim() &&
      !/^\s*```/.test(lines[i]) && !/^#{1,4}\s/.test(lines[i]) && !/^\s*>/.test(lines[i]) &&
      !bullet.test(lines[i]) && !numbered.test(lines[i])
    ) para.push(lines[i++]);
    out.push({ t: 'p', text: para.join('\n') });
  }
  return out;
}

function blocks(text: string): ReactNode[] {
  return parse(text).map((b, k) => {
    switch (b.t) {
      case 'code': return <CodeBlock key={k} lang={b.lang} body={b.body} />;
      case 'h': {
        const Tag = (['h3', 'h3', 'h4', 'h5'] as const)[b.level - 1];
        return <Tag key={k} className="md-h">{inline(b.text)}</Tag>;
      }
      case 'ul': return <ul key={k}>{b.items.map((it, j) => <li key={j}>{inline(it)}</li>)}</ul>;
      case 'ol': return <ol key={k} start={b.start}>{b.items.map((it, j) => <li key={j}>{inline(it)}</li>)}</ol>;
      case 'quote': return <blockquote key={k}>{inline(b.text)}</blockquote>;
      case 'hr': return <hr key={k} />;
      case 'table':
        return (
          <div key={k} className="md-table">
            <table>
              <thead><tr>{b.head.map((c, j) => <th key={j}>{inline(c)}</th>)}</tr></thead>
              <tbody>{b.rows.map((r, j) => <tr key={j}>{r.map((c, x) => <td key={x}>{inline(c)}</td>)}</tr>)}</tbody>
            </table>
          </div>
        );
      default: return <p key={k}>{inline(b.text)}</p>;
    }
  });
}

function CodeBlock({ lang, body }: { lang: string; body: string }) {
  const [copied, setCopied] = useState(false);
  return (
    <div className="md-code-block">
      <div className="md-code-head">
        <span>{lang || 'código'}</span>
        <button
          onClick={() => {
            call('copy', { text: body });
            setCopied(true);
            setTimeout(() => setCopied(false), 1500);
          }}
        >
          {copied ? <Icon.check width={14} height={14} /> : <Icon.copy width={14} height={14} />}
          {copied ? 'Copiado' : 'Copiar'}
        </button>
      </div>
      <pre>{body}</pre>
    </div>
  );
}

const INLINE = /(\*\*[^*\n]+\*\*|__[^_\n]+__|`[^`\n]+`|\[[^\]\n]+\]\(https?:\/\/[^\s)]+\)|https?:\/\/[^\s)<]+|(?<![\w*])\*[^*\s][^*\n]*\*(?!\w)|(?<!\w)_[^_\s][^_\n]*_(?!\w)|\n)/g;

function inline(text: string): ReactNode[] {
  const out: ReactNode[] = [];
  let last = 0;
  let k = 0;
  for (const m of text.matchAll(INLINE)) {
    const idx = m.index ?? 0;
    if (idx > last) out.push(text.slice(last, idx));
    const t = m[0];
    if (t === '\n') out.push(<br key={k++} />);
    else if (t.startsWith('**') || t.startsWith('__')) out.push(<strong key={k++}>{inline(t.slice(2, -2))}</strong>);
    else if (t.startsWith('`')) out.push(<code key={k++} className="md-code">{t.slice(1, -1)}</code>);
    else if (t.startsWith('[')) {
      const [, label, href] = t.match(/^\[([^\]]+)\]\((.+)\)$/)!;
      out.push(<a key={k++} href={href} target="_blank" rel="noreferrer">{label}</a>);
    } else if (t.startsWith('http')) out.push(<a key={k++} href={t} target="_blank" rel="noreferrer">{t}</a>);
    else out.push(<em key={k++}>{t.slice(1, -1)}</em>);
    last = idx + t.length;
  }
  if (last < text.length) out.push(text.slice(last));
  return out;
}
