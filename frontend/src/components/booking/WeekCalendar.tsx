'use client'
import { Fragment } from 'react'
import { Booking } from '@/lib/types'
import BookingBlock from './BookingBlock'

const HOURS = Array.from({ length: 24 }, (_, i) => i)
const WEEKDAY_LABELS = ['월', '화', '수', '목', '금', '토', '일']

function startOfWeek(d: Date): Date {
  const monday = new Date(d)
  const dow = monday.getDay() || 7
  monday.setDate(monday.getDate() - (dow - 1))
  monday.setHours(0, 0, 0, 0)
  return monday
}

export default function WeekCalendar({
  date, bookings, onCellClick, onBookingClick,
}: {
  date: Date
  bookings: Booking[]
  onCellClick: (day: Date, hour: number) => void
  onBookingClick: (b: Booking) => void
}) {
  const monday = startOfWeek(date)
  const days = Array.from({ length: 7 }, (_, i) => {
    const d = new Date(monday); d.setDate(d.getDate() + i); return d
  })

  // Group bookings by yyyy-mm-dd (KST)
  const byDate = new Map<string, Booking[]>()
  bookings.forEach(b => {
    const key = new Date(b.startAt).toLocaleDateString('en-CA', { timeZone: 'Asia/Seoul' })
    const list = byDate.get(key) ?? []
    list.push(b); byDate.set(key, list)
  })

  return (
    <div className="border border-border rounded overflow-auto" role="grid">
      <div className="grid" style={{ gridTemplateColumns: `60px repeat(7, minmax(120px, 1fr))` }}>
        <div className="sticky top-0 bg-card border-b border-border h-8" />
        {days.map((d, i) => (
          <div key={i} className="sticky top-0 bg-card border-b border-border px-2 py-1 text-sm font-medium">
            {WEEKDAY_LABELS[i]} {d.getDate()}
          </div>
        ))}
        <div className="grid"
             style={{ gridTemplateRows: `repeat(48, 1.2rem)`, gridColumn: '1 / -1', gridTemplateColumns: `60px repeat(7, minmax(120px, 1fr))` }}>
          {HOURS.map(h => (
            <div key={h} className="text-xs text-muted-foreground text-right pr-2"
                 style={{ gridRow: `${h * 2 + 1} / span 2`, gridColumn: 1 }}>
              {h.toString().padStart(2, '0')}:00
            </div>
          ))}
          {days.map((d, di) => {
            const key = d.toLocaleDateString('en-CA', { timeZone: 'Asia/Seoul' })
            const dayBookings = byDate.get(key) ?? []
            return (
              <Fragment key={`col-${di}`}>
                {HOURS.map(h => (
                  <button key={`${di}-${h}`} onClick={() => onCellClick(d, h)}
                          role="gridcell"
                          className="border-t border-l border-border hover:bg-muted/40 text-left"
                          style={{ gridRow: `${h * 2 + 1} / span 2`, gridColumn: di + 2 }} />
                ))}
                {dayBookings.map(b => (
                  <BookingBlock key={b.id} booking={b} columnStart={di + 2}
                                onClick={() => onBookingClick(b)} />
                ))}
              </Fragment>
            )
          })}
        </div>
      </div>
    </div>
  )
}
