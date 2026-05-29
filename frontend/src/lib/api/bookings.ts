import { apiClient } from './client'
import { Booking } from '../types'

export async function listBookings(params: {
  start: string; end: string; roomId?: string
}): Promise<Booking[]> {
  const { data } = await apiClient.get<Booking[]>('/api/bookings', { params })
  return data
}

export async function listMyBookings(params: {
  start: string; end: string
}): Promise<Booking[]> {
  const { data } = await apiClient.get<Booking[]>('/api/bookings/me', { params })
  return data
}

export async function getBooking(id: string): Promise<Booking> {
  const { data } = await apiClient.get<Booking>(`/api/bookings/${id}`)
  return data
}

export async function createBooking(body: {
  roomId: string; title: string; memo?: string
  startAt: string; endAt: string; attendeeIds?: string[]
}): Promise<Booking> {
  const { data } = await apiClient.post<Booking>('/api/bookings', body)
  return data
}

export async function updateBooking(id: string, body: Partial<{
  roomId: string; title: string; memo: string
  startAt: string; endAt: string; attendeeIds: string[]
}>): Promise<Booking> {
  const { data } = await apiClient.patch<Booking>(`/api/bookings/${id}`, body)
  return data
}

export async function deleteBooking(id: string): Promise<void> {
  await apiClient.delete(`/api/bookings/${id}`)
}
