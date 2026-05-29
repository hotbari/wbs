'use client'
import { useState } from 'react'
import { Booking } from '@/lib/types'
import { useAuth } from '@/lib/hooks/useAuth'
import { useDeleteBooking } from '@/lib/hooks/useBookings'
import BookingFormModal from './BookingFormModal'

export default function BookingDetailModal({
  booking,
  onClose,
}: {
  booking: Booking
  onClose: () => void
}) {
  const { user, isAdmin } = useAuth()
  const canEdit = isAdmin || user?.employeeId === booking.host.id
  const del = useDeleteBooking()
  const [editing, setEditing] = useState(false)

  if (editing) return <BookingFormModal initial={booking} editingId={booking.id} onClose={onClose} />

  async function cancel() {
    if (!confirm('정말 취소하시겠어요?')) return
    await del.mutateAsync(booking.id)
    onClose()
  }

  const fmt = (iso: string) =>
    new Date(iso).toLocaleString('ko-KR', { timeZone: 'Asia/Seoul' })

  return (
    <div className="fixed inset-0 bg-black/40 flex items-center justify-center z-50">
      <div className="bg-card rounded-lg p-6 w-[440px] space-y-3">
        <h2 className="text-lg font-semibold">{booking.title}</h2>
        <dl className="text-sm space-y-1">
          <div>
            <dt className="inline text-muted-foreground">회의실: </dt>
            <dd className="inline">{booking.room.name}</dd>
          </div>
          <div>
            <dt className="inline text-muted-foreground">시간: </dt>
            <dd className="inline">
              {fmt(booking.startAt)} – {fmt(booking.endAt)}
            </dd>
          </div>
          <div>
            <dt className="inline text-muted-foreground">예약자: </dt>
            <dd className="inline">{booking.host.fullName}</dd>
          </div>
          {booking.attendees.length > 0 && (
            <div>
              <dt className="inline text-muted-foreground">참석자: </dt>
              <dd className="inline">
                {booking.attendees.map((a) => a.fullName).join(', ')}
              </dd>
            </div>
          )}
          {booking.memo && (
            <div>
              <dt className="inline text-muted-foreground">메모: </dt>
              <dd className="inline whitespace-pre-wrap">{booking.memo}</dd>
            </div>
          )}
        </dl>
        <div className="flex justify-end gap-2 pt-2">
          <button onClick={onClose} className="text-sm">
            닫기
          </button>
          {canEdit && (
            <button onClick={() => setEditing(true)} className="text-sm">
              수정
            </button>
          )}
          {canEdit && (
            <button onClick={cancel} className="text-sm text-destructive">
              취소
            </button>
          )}
        </div>
      </div>
    </div>
  )
}
