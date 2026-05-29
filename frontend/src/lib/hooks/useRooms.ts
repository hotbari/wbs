'use client'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { listRooms, createRoom, updateRoom, deleteRoom } from '@/lib/api/rooms'

export function useRoomList(activeOnly = true) {
  return useQuery({
    queryKey: ['rooms', { activeOnly }],
    queryFn: () => listRooms(activeOnly),
  })
}

export function useCreateRoom() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: createRoom,
    onSuccess: () => qc.invalidateQueries({ queryKey: ['rooms'] }),
  })
}

export function useUpdateRoom(id: string) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: Parameters<typeof updateRoom>[1]) => updateRoom(id, body),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['rooms'] }),
  })
}

export function useDeleteRoom() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: deleteRoom,
    onSuccess: () => qc.invalidateQueries({ queryKey: ['rooms'] }),
  })
}
