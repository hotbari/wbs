'use client'
import { Booking } from '@/lib/types'

// Row index 1 = 00:00–00:30, 2 = 00:30–01:00, ..., 48 = 23:30–24:00. (CSS grid-row is 1-indexed.)
function rowStart(iso: string): number {
  const d = new Date(iso)
  const hkst = d.toLocaleString('en-US', { timeZone: 'Asia/Seoul', hour: '2-digit', minute: '2-digit', hour12: false })
  const [h, m] = hkst.split(':').map(Number)
  return Math.floor((h * 60 + m) / 30) + 1
}

export default function BookingBlock({
  booking, columnStart, onClick,
}: {
  booking: Booking
  columnStart: number   // 1-indexed grid column
  onClick: () => void
}) {
  const start = rowStart(booking.startAt)
  const end = rowStart(booking.endAt)
  const span = Math.max(1, end - start)
  return (
    <button
      onClick={onClick}
      role="button"
      aria-label={`${booking.title}, ${new Date(booking.startAt).toLocaleString('ko-KR', { timeZone: 'Asia/Seoul' })}`}
      style={{ gridRow: `${start} / span ${span}`, gridColumn: columnStart }}
      className="m-0.5 rounded bg-accent/80 text-white text-xs px-2 py-1 text-left overflow-hidden hover:bg-accent"
    >
      <div className="font-medium truncate">{booking.title}</div>
      <div className="opacity-80 truncate">{booking.host.fullName}</div>
    </button>
  )
}
