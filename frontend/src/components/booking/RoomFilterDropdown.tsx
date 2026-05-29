'use client'
import { Room } from '@/lib/types'

export default function RoomFilterDropdown({
  rooms, value, onChange,
}: { rooms: Room[]; value: string; onChange: (id: string) => void }) {
  return (
    <select value={value} onChange={e => onChange(e.target.value)}
            className="text-sm border border-border rounded px-2 py-1">
      <option value="">전체 회의실</option>
      {rooms.map(r => <option key={r.id} value={r.id}>{r.name}</option>)}
    </select>
  )
}
