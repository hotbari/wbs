'use client'
import { useMemo, useState } from 'react'
import { Booking } from '@/lib/types'
import { useRoomList } from '@/lib/hooks/useRooms'
import { useBookingsInRange } from '@/lib/hooks/useBookings'
import ViewToggle, { CalendarView } from '@/components/booking/ViewToggle'
import DateNavigator from '@/components/booking/DateNavigator'
import DayRoomGrid from '@/components/booking/DayRoomGrid'
import WeekCalendar from '@/components/booking/WeekCalendar'
import RoomFilterDropdown from '@/components/booking/RoomFilterDropdown'
import BookingFormModal from '@/components/booking/BookingFormModal'
import BookingDetailModal from '@/components/booking/BookingDetailModal'

function startOfDayKST(d: Date): Date {
  const x = new Date(d)
  x.setHours(0, 0, 0, 0)
  return x
}
function startOfWeekKST(d: Date): Date {
  const monday = startOfDayKST(d)
  const dow = monday.getDay() || 7
  monday.setDate(monday.getDate() - (dow - 1))
  return monday
}

export default function BookingsPage() {
  const [view, setView] = useState<CalendarView>('day')
  const [date, setDate] = useState(() => new Date())
  const [filterRoomId, setFilterRoomId] = useState('')
  const [formInitial, setFormInitial] = useState<{ roomId?: string; startAt?: string; endAt?: string } | null>(null)
  const [detail, setDetail] = useState<Booking | null>(null)

  const { data: rooms = [] } = useRoomList(true)

  const { start, end } = useMemo(() => {
    if (view === 'day') {
      const s = startOfDayKST(date); const e = new Date(s); e.setDate(e.getDate() + 1)
      return { start: s.toISOString(), end: e.toISOString() }
    } else {
      const s = startOfWeekKST(date); const e = new Date(s); e.setDate(e.getDate() + 7)
      return { start: s.toISOString(), end: e.toISOString() }
    }
  }, [date, view])

  const { data: bookings = [] } = useBookingsInRange(start, end, view === 'week' ? (filterRoomId || undefined) : undefined)

  function handleCellClickDay(roomId: string, hour: number) {
    const s = startOfDayKST(date); s.setHours(hour, 0, 0, 0)
    const e = new Date(s); e.setHours(hour + 1, 0, 0, 0)
    setFormInitial({ roomId, startAt: s.toISOString(), endAt: e.toISOString() })
  }
  function handleCellClickWeek(day: Date, hour: number) {
    const s = new Date(day); s.setHours(hour, 0, 0, 0)
    const e = new Date(s); e.setHours(hour + 1, 0, 0, 0)
    setFormInitial({ roomId: filterRoomId || undefined, startAt: s.toISOString(), endAt: e.toISOString() })
  }

  return (
    <div className="space-y-4">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-2xl font-semibold">회의실 예약</h1>
        <div className="flex items-center gap-3">
          <DateNavigator date={date} view={view} onChange={setDate} />
          <ViewToggle value={view} onChange={setView} />
          {view === 'week' && <RoomFilterDropdown rooms={rooms} value={filterRoomId} onChange={setFilterRoomId} />}
          <button onClick={() => setFormInitial({})}
                  className="rounded bg-accent text-white px-3 py-1.5 text-sm">+ 예약하기</button>
        </div>
      </header>

      {view === 'day'
        ? <DayRoomGrid date={date} rooms={rooms} bookings={bookings}
                       onCellClick={handleCellClickDay} onBookingClick={setDetail} />
        : <WeekCalendar date={date} bookings={bookings}
                        onCellClick={handleCellClickWeek} onBookingClick={setDetail} />}

      {formInitial && (
        <BookingFormModal
          initial={{ roomId: formInitial.roomId, startAt: formInitial.startAt, endAt: formInitial.endAt }}
          onClose={() => setFormInitial(null)}
        />
      )}
      {detail && <BookingDetailModal booking={detail} onClose={() => setDetail(null)} />}
    </div>
  )
}
