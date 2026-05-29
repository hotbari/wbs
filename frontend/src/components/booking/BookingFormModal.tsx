'use client'
import { useState } from 'react'
import { useRoomList } from '@/lib/hooks/useRooms'
import { useCreateBooking, useUpdateBooking } from '@/lib/hooks/useBookings'
import { Booking } from '@/lib/types'
import AttendeeMultiSelect from './AttendeeMultiSelect'

export interface BookingFormModalProps {
  initial?: Partial<Booking> & { roomId?: string }
  editingId?: string
  onClose: () => void
}

// Convert ISO instant <-> "yyyy-MM-ddTHH:mm" for <input type="datetime-local">.
// Input value is interpreted as the user's local time (assumed KST) and converted back to UTC for the API.
function isoToLocal(iso?: string): string {
  if (!iso) return ''
  const d = new Date(iso)
  const pad = (n: number) => n.toString().padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}
function localToIso(local: string): string {
  return new Date(local).toISOString()
}

export default function BookingFormModal({ initial, editingId, onClose }: BookingFormModalProps) {
  const { data: rooms = [] } = useRoomList(true)
  const create = useCreateBooking()
  const update = useUpdateBooking(editingId ?? '')

  const [roomId, setRoomId] = useState(initial?.room?.id ?? initial?.roomId ?? '')
  const [title, setTitle] = useState(initial?.title ?? '')
  const [memo, setMemo] = useState(initial?.memo ?? '')
  const [startLocal, setStartLocal] = useState(isoToLocal(initial?.startAt))
  const [endLocal, setEndLocal] = useState(isoToLocal(initial?.endAt))
  const [attendees, setAttendees] = useState<{ id: string; fullName: string }[]>(
    initial?.attendees ?? [],
  )
  const [error, setError] = useState<string | null>(null)

  async function submit(e: React.FormEvent) {
    e.preventDefault()
    setError(null)
    if (new Date(endLocal) <= new Date(startLocal)) {
      setError('종료 시간은 시작 시간보다 늦어야 합니다.')
      return
    }
    const body = {
      roomId,
      title,
      memo: memo || undefined,
      startAt: localToIso(startLocal),
      endAt: localToIso(endLocal),
      attendeeIds: attendees.map((a) => a.id),
    }
    try {
      if (editingId) await update.mutateAsync(body)
      else await create.mutateAsync(body)
      onClose()
    } catch (e: unknown) {
      const err = e as { response?: { status?: number; data?: { message?: string } } }
      const status = err.response?.status
      const message = err.response?.data?.message ?? '알 수 없는 오류'
      if (status === 409) setError(message)
      else if (status === 400) setError(message)
      else if (status === 403) {
        setError('권한이 없습니다')
        setTimeout(onClose, 1500)
      } else setError(message)
    }
  }

  return (
    <div className="fixed inset-0 bg-black/40 flex items-center justify-center z-50">
      <form onSubmit={submit} className="bg-card rounded-lg p-6 w-[480px] space-y-3">
        <h2 className="text-lg font-semibold">{editingId ? '예약 수정' : '새 예약'}</h2>
        {error && <p className="text-sm text-destructive">{error}</p>}
        <label className="block text-sm">
          회의실
          <select
            value={roomId}
            onChange={(e) => setRoomId(e.target.value)}
            required
            className="block w-full mt-1 border border-border rounded px-2 py-1"
          >
            <option value="">선택…</option>
            {rooms.map((r) => (
              <option key={r.id} value={r.id}>
                {r.name}
              </option>
            ))}
          </select>
        </label>
        <label className="block text-sm">
          제목
          <input
            value={title}
            onChange={(e) => setTitle(e.target.value)}
            required
            maxLength={200}
            className="block w-full mt-1 border border-border rounded px-2 py-1"
          />
        </label>
        <div className="grid grid-cols-2 gap-2">
          <label className="block text-sm">
            시작
            <input
              type="datetime-local"
              step={1800}
              value={startLocal}
              onChange={(e) => setStartLocal(e.target.value)}
              required
              className="block w-full mt-1 border border-border rounded px-2 py-1"
            />
          </label>
          <label className="block text-sm">
            종료
            <input
              type="datetime-local"
              step={1800}
              value={endLocal}
              onChange={(e) => setEndLocal(e.target.value)}
              required
              className="block w-full mt-1 border border-border rounded px-2 py-1"
            />
          </label>
        </div>
        <label className="block text-sm">
          메모
          <textarea
            value={memo}
            onChange={(e) => setMemo(e.target.value)}
            rows={3}
            className="block w-full mt-1 border border-border rounded px-2 py-1"
          />
        </label>
        <div className="text-sm">
          <p className="mb-1">참석자</p>
          <AttendeeMultiSelect value={attendees} onChange={setAttendees} />
        </div>
        <div className="flex justify-end gap-2 pt-2">
          <button type="button" onClick={onClose} className="text-sm">
            취소
          </button>
          <button
            type="submit"
            disabled={create.isPending || update.isPending}
            className="text-sm bg-accent text-white px-3 py-1.5 rounded disabled:opacity-50"
          >
            저장
          </button>
        </div>
      </form>
    </div>
  )
}
