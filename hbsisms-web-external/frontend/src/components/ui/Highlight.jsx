import { plainText } from '@/utils/text'

/** Tô đậm (thẻ <mark>) phần chữ khớp với từ khóa — gõ không dấu vẫn tô được. */
export default function Highlight({ text, query }) {
  const source = String(text ?? '')
  const q = String(query ?? '').trim()
  const at = q ? plainText(source).indexOf(plainText(q)) : -1
  if (at < 0) return source
  const chars = Array.from(source)
  const len = Array.from(q).length
  return (
    <>
      {chars.slice(0, at).join('')}
      <mark>{chars.slice(at, at + len).join('')}</mark>
      {chars.slice(at + len).join('')}
    </>
  )
}
