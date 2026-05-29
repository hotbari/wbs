import { apiClient } from './client'
import { Room } from '../types'

export async function listRooms(activeOnly = true): Promise<Room[]> {
  const { data } = await apiClient.get<Room[]>('/api/rooms', { params: { active: activeOnly } })
  return data
}

export async function getRoom(id: string): Promise<Room> {
  const { data } = await apiClient.get<Room>(`/api/rooms/${id}`)
  return data
}

export async function createRoom(body: {
  name: string; capacity: number; location?: string; equipment?: string[]
}): Promise<Room> {
  const { data } = await apiClient.post<Room>('/api/rooms', body)
  return data
}

export async function updateRoom(id: string, body: Partial<{
  name: string; capacity: number; location: string; equipment: string[]; isActive: boolean
}>): Promise<Room> {
  const { data } = await apiClient.patch<Room>(`/api/rooms/${id}`, body)
  return data
}

export async function deleteRoom(id: string): Promise<void> {
  await apiClient.delete(`/api/rooms/${id}`)
}
