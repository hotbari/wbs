'use client'
import { CalendarView } from './ViewToggle'

export default function DateNavigator({ date, view, onChange }: {
  date: Date; view: CalendarView; onChange: (d: Date) => void
}) {
  function shift(direction: -1 | 1) {
    const next = new Date(date)
    if (view === 'day') next.setDate(next.getDate() + direction)
    else next.setDate(next.getDate() + 7 * direction)
    onChange(next)
  }
  const label = view === 'day'
    ? date.toLocaleDateString('ko-KR', { timeZone: 'Asia/Seoul', year: 'numeric', month: 'long', day: 'numeric', weekday: 'short' })
    : (() => {
        const monday = new Date(date); const dow = monday.getDay() || 7; monday.setDate(monday.getDate() - (dow - 1))
        const sunday = new Date(monday); sunday.setDate(sunday.getDate() + 6)
        const f = (d: Date) => d.toLocaleDateString('ko-KR', { timeZone: 'Asia/Seoul', month: 'short', day: 'numeric' })
        return `${f(monday)} – ${f(sunday)}`
      })()
  return (
    <div className="flex items-center gap-2 text-sm">
      <button onClick={() => shift(-1)} aria-label="이전" className="px-2 py-1 border border-border rounded">←</button>
      <button onClick={() => onChange(new Date())} className="px-2 py-1 border border-border rounded">오늘</button>
      <button onClick={() => shift(1)} aria-label="다음" className="px-2 py-1 border border-border rounded">→</button>
      <span className="ml-2 font-medium">{label}</span>
    </div>
  )
}
