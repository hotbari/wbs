'use client'
import { useEffect, useState } from 'react'
import { listEmployees } from '@/lib/api/employees'
import { EmployeeSummary } from '@/lib/types'

export interface AttendeeMultiSelectProps {
  value: { id: string; fullName: string }[]
  onChange: (next: { id: string; fullName: string }[]) => void
}

export default function AttendeeMultiSelect({ value, onChange }: AttendeeMultiSelectProps) {
  const [query, setQuery] = useState('')
  const [results, setResults] = useState<EmployeeSummary[]>([])

  useEffect(() => {
    if (!query) {
      setResults([])
      return
    }
    const handle = setTimeout(async () => {
      const page = await listEmployees({ search: query, pageSize: 8 })
      setResults(page.data)
    }, 200)
    return () => clearTimeout(handle)
  }, [query])

  function add(emp: EmployeeSummary) {
    if (value.some((v) => v.id === emp.id)) return
    onChange([...value, { id: emp.id, fullName: emp.fullName }])
    setQuery('')
    setResults([])
  }

  return (
    <div className="space-y-2">
      <div className="flex flex-wrap gap-1">
        {value.map((v) => (
          <span
            key={v.id}
            className="bg-muted text-xs rounded px-2 py-0.5 flex items-center gap-1"
          >
            {v.fullName}
            <button
              type="button"
              onClick={() => onChange(value.filter((x) => x.id !== v.id))}
              aria-label={`${v.fullName} 제거`}
            >
              ×
            </button>
          </span>
        ))}
      </div>
      <input
        value={query}
        onChange={(e) => setQuery(e.target.value)}
        placeholder="이름/이메일로 검색"
        className="w-full border border-border rounded px-2 py-1 text-sm"
      />
      {results.length > 0 && (
        <ul className="border border-border rounded max-h-40 overflow-auto">
          {results.map((r) => (
            <li key={r.id}>
              <button
                type="button"
                onClick={() => add(r)}
                className="w-full text-left px-2 py-1 text-sm hover:bg-muted"
              >
                {r.fullName}{' '}
                <span className="text-muted-foreground">({r.department})</span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}
