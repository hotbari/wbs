'use client'
import { Room, Booking } from '@/lib/types'
import BookingBlock from './BookingBlock'

const HOURS = Array.from({ length: 24 }, (_, i) => i)

export default function DayRoomGrid({
  date, rooms, bookings, onCellClick, onBookingClick,
}: {
  date: Date
  rooms: Room[]
  bookings: Booking[]
  onCellClick: (roomId: string, hour: number) => void
  onBookingClick: (b: Booking) => void
}) {
  const byRoom = new Map<string, Booking[]>()
  bookings.forEach(b => {
    const list = byRoom.get(b.room.id) ?? []
    list.push(b)
    byRoom.set(b.room.id, list)
  })

  return (
    <div className="border border-border rounded overflow-auto" role="grid"
         aria-label={`${date.toLocaleDateString('ko-KR')} 회의실 캘린더`}>
      <div className="grid" style={{ gridTemplateColumns: `60px repeat(${rooms.length}, minmax(140px, 1fr))` }}>
        {/* Header row */}
        <div className="sticky top-0 bg-card border-b border-border h-8" />
        {rooms.map(r => (
          <div key={r.id} className="sticky top-0 bg-card border-b border-border px-2 py-1 text-sm font-medium">
            {r.name}
          </div>
        ))}
        {/* Time column + room columns: each hour = 2 grid rows of 30 min */}
        <div className="grid"
             style={{ gridTemplateRows: `repeat(48, 1.2rem)`, gridColumn: '1 / -1', gridTemplateColumns: `60px repeat(${rooms.length}, minmax(140px, 1fr))` }}>
          {HOURS.map(h => (
            <div key={h} className="text-xs text-muted-foreground text-right pr-2"
                 style={{ gridRow: `${h * 2 + 1} / span 2`, gridColumn: 1 }}>
              {h.toString().padStart(2, '0')}:00
            </div>
          ))}
          {rooms.map((room, idx) => (
            <RoomColumn key={room.id} room={room} columnStart={idx + 2}
                        bookings={byRoom.get(room.id) ?? []}
                        onCellClick={(hour) => onCellClick(room.id, hour)}
                        onBookingClick={onBookingClick} />
          ))}
        </div>
      </div>
    </div>
  )
}

function RoomColumn({ room, columnStart, bookings, onCellClick, onBookingClick }: {
  room: Room; columnStart: number; bookings: Booking[]
  onCellClick: (hour: number) => void; onBookingClick: (b: Booking) => void
}) {
  return (
    <>
      {HOURS.map(h => (
        <button key={h} onClick={() => onCellClick(h)}
                role="gridcell" aria-label={`${room.name} ${h}:00`}
                className="border-t border-l border-border hover:bg-muted/40 text-left"
                style={{ gridRow: `${h * 2 + 1} / span 2`, gridColumn: columnStart }}>
        </button>
      ))}
      {bookings.map(b => (
        <BookingBlock key={b.id} booking={b} columnStart={columnStart} onClick={() => onBookingClick(b)} />
      ))}
    </>
  )
}
