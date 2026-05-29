'use client'
export type CalendarView = 'day' | 'week'

export default function ViewToggle({ value, onChange }: { value: CalendarView; onChange: (v: CalendarView) => void }) {
  return (
    <div className="inline-flex border border-border rounded overflow-hidden text-sm">
      {(['day', 'week'] as const).map(v => (
        <button key={v}
          className={`px-3 py-1 ${value === v ? 'bg-accent text-white' : 'bg-card text-foreground'}`}
          onClick={() => onChange(v)}>
          {v === 'day' ? '일' : '주'}
        </button>
      ))}
    </div>
  )
}
