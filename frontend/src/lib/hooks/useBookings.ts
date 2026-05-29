'use client'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { listBookings, listMyBookings, createBooking, updateBooking, deleteBooking } from '@/lib/api/bookings'

export function useBookingsInRange(start: string, end: string, roomId?: string) {
  return useQuery({
    queryKey: ['bookings', { start, end, roomId }],
    queryFn: () => listBookings({ start, end, roomId }),
    enabled: !!start && !!end,
    staleTime: 60_000,
  })
}

export function useMyBookings(start: string, end: string) {
  return useQuery({
    queryKey: ['bookings', 'me', { start, end }],
    queryFn: () => listMyBookings({ start, end }),
    enabled: !!start && !!end,
    staleTime: 60_000,
  })
}

export function useCreateBooking() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: createBooking,
    onSuccess: () => qc.invalidateQueries({ queryKey: ['bookings'] }),
  })
}

export function useUpdateBooking(id: string) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: Parameters<typeof updateBooking>[1]) => updateBooking(id, body),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['bookings'] }),
  })
}

export function useDeleteBooking() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: deleteBooking,
    onSuccess: () => qc.invalidateQueries({ queryKey: ['bookings'] }),
  })
}
