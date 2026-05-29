'use client'
import { useState } from 'react'
import AdminGuard from '@/components/guards/AdminGuard'
import { useRoomList, useCreateRoom, useUpdateRoom, useDeleteRoom } from '@/lib/hooks/useRooms'
import type { Room } from '@/lib/types'
import { Card, CardBody, Input, Button, EmptyState, PageTransition } from '@/components/ui/primitives'
import { PencilSimple, Prohibit, DoorOpen, Plus, WarningCircle } from '@phosphor-icons/react'

interface RoomFormState {
  name: string
  capacity: number
  location: string
  equipment: string
}

const emptyForm: RoomFormState = { name: '', capacity: 4, location: '', equipment: '' }

function buildBody(form: RoomFormState) {
  return {
    name: form.name,
    capacity: form.capacity,
    location: form.location.trim() || undefined,
    equipment: form.equipment.split(',').map(s => s.trim()).filter(Boolean),
  }
}

function RoomEditRow({ room, onCancel }: { room: Room; onCancel: () => void }) {
  const [form, setForm] = useState<RoomFormState>({
    name: room.name,
    capacity: room.capacity,
    location: room.location ?? '',
    equipment: room.equipment.join(', '),
  })
  const { mutate: update, isPending } = useUpdateRoom(room.id)

  return (
    <>
      <td className="py-2 px-4">
        <Input value={form.name} onChange={e => setForm(f => ({ ...f, name: e.target.value }))} maxLength={100} />
      </td>
      <td className="py-2 px-4">
        <Input
          type="number"
          min={1}
          value={form.capacity}
          onChange={e => setForm(f => ({ ...f, capacity: parseInt(e.target.value, 10) || 1 }))}
          className="w-20"
        />
      </td>
      <td className="py-2 px-4">
        <Input value={form.location} onChange={e => setForm(f => ({ ...f, location: e.target.value }))} maxLength={200} />
      </td>
      <td className="py-2 px-4">
        <Input value={form.equipment} onChange={e => setForm(f => ({ ...f, equipment: e.target.value }))} placeholder="쉼표 구분" />
      </td>
      <td className="py-2 px-4 text-muted-foreground">{room.isActive ? '활성' : '비활성'}</td>
      <td className="py-2 px-4">
        <div className="flex gap-2">
          <Button size="sm" loading={isPending} onClick={() => update(buildBody(form), { onSuccess: onCancel })}>
            저장
          </Button>
          <Button variant="ghost" size="sm" onClick={onCancel}>취소</Button>
        </div>
      </td>
    </>
  )
}

export default function AdminRoomsPage() {
  const [showInactive, setShowInactive] = useState(false)
  const { data: rooms } = useRoomList(!showInactive)
  const { mutate: create, isPending: creating, error: createError } = useCreateRoom()
  const { mutate: del, error: deleteError } = useDeleteRoom()
  const [editingId, setEditingId] = useState<string | null>(null)
  const [newForm, setNewForm] = useState<RoomFormState>(emptyForm)

  const createMsg = (createError as { response?: { data?: { message?: string } } } | null)?.response?.data?.message
  const deleteMsg = (deleteError as { response?: { data?: { message?: string } } } | null)?.response?.data?.message

  return (
    <AdminGuard>
      <PageTransition>
        <div className="space-y-6 max-w-5xl">
          <div className="flex justify-between items-center">
            <h1 className="text-2xl font-semibold tracking-tight">회의실 관리</h1>
            <label className="text-sm flex items-center gap-2 text-muted-foreground">
              <input
                type="checkbox"
                checked={showInactive}
                onChange={e => setShowInactive(e.target.checked)}
                className="rounded border-border"
              />
              비활성 포함
            </label>
          </div>

          <Card>
            <CardBody>
              <form
                onSubmit={e => {
                  e.preventDefault()
                  create(buildBody(newForm), { onSuccess: () => setNewForm(emptyForm) })
                }}
                className="flex flex-wrap gap-2"
              >
                <Input
                  placeholder="이름"
                  value={newForm.name}
                  onChange={e => setNewForm(f => ({ ...f, name: e.target.value }))}
                  className="flex-1 min-w-[140px]"
                  maxLength={100}
                  required
                />
                <Input
                  type="number"
                  placeholder="수용 인원"
                  min={1}
                  value={newForm.capacity}
                  onChange={e => setNewForm(f => ({ ...f, capacity: parseInt(e.target.value, 10) || 1 }))}
                  className="w-28"
                  required
                />
                <Input
                  placeholder="위치"
                  value={newForm.location}
                  onChange={e => setNewForm(f => ({ ...f, location: e.target.value }))}
                  className="w-40"
                  maxLength={200}
                />
                <Input
                  placeholder="장비 (쉼표 구분)"
                  value={newForm.equipment}
                  onChange={e => setNewForm(f => ({ ...f, equipment: e.target.value }))}
                  className="flex-1 min-w-[180px]"
                />
                <Button type="submit" loading={creating}><Plus className="h-4 w-4" />추가</Button>
              </form>
            </CardBody>
          </Card>

          {createMsg && (
            <div className="flex items-center gap-2 text-destructive text-sm bg-destructive-light border border-destructive/20 rounded-[var(--radius-md)] px-3 py-2">
              <WarningCircle className="h-4 w-4 shrink-0" weight="bold" />{createMsg}
            </div>
          )}
          {deleteMsg && (
            <div className="flex items-center gap-2 text-destructive text-sm bg-destructive-light border border-destructive/20 rounded-[var(--radius-md)] px-3 py-2">
              <WarningCircle className="h-4 w-4 shrink-0" weight="bold" />{deleteMsg}
            </div>
          )}

          <Card>
            <CardBody className="p-0">
              <div className="overflow-x-auto">
                <table className="w-full text-sm">
                  <thead>
                    <tr className="border-b border-border">
                      <th className="text-left text-[11px] font-semibold uppercase tracking-wider text-muted-foreground py-3 px-4">이름</th>
                      <th className="text-left text-[11px] font-semibold uppercase tracking-wider text-muted-foreground py-3 px-4">수용</th>
                      <th className="text-left text-[11px] font-semibold uppercase tracking-wider text-muted-foreground py-3 px-4">위치</th>
                      <th className="text-left text-[11px] font-semibold uppercase tracking-wider text-muted-foreground py-3 px-4">장비</th>
                      <th className="text-left text-[11px] font-semibold uppercase tracking-wider text-muted-foreground py-3 px-4">상태</th>
                      <th className="py-3 px-4"></th>
                    </tr>
                  </thead>
                  <tbody>
                    {rooms?.map(room => (
                      <tr key={room.id} className="border-b border-border last:border-0 hover:bg-muted/50 transition-colors">
                        {editingId === room.id ? (
                          <RoomEditRow room={room} onCancel={() => setEditingId(null)} />
                        ) : (
                          <>
                            <td className="py-3 px-4">{room.name}</td>
                            <td className="py-3 px-4">{room.capacity}</td>
                            <td className="py-3 px-4 text-muted-foreground">{room.location ?? '—'}</td>
                            <td className="py-3 px-4 text-muted-foreground">
                              {room.equipment.length > 0 ? room.equipment.join(', ') : '—'}
                            </td>
                            <td className="py-3 px-4">
                              <span className={room.isActive ? 'text-foreground' : 'text-muted-foreground'}>
                                {room.isActive ? '활성' : '비활성'}
                              </span>
                            </td>
                            <td className="py-3 px-4">
                              <div className="flex gap-1">
                                <Button variant="ghost" size="sm" onClick={() => setEditingId(room.id)}>
                                  <PencilSimple className="h-3.5 w-3.5" />
                                </Button>
                                {room.isActive && (
                                  <Button
                                    variant="ghost"
                                    size="sm"
                                    onClick={() => del(room.id)}
                                    className="text-destructive hover:text-destructive hover:bg-destructive-light"
                                  >
                                    <Prohibit className="h-3.5 w-3.5" />비활성화
                                  </Button>
                                )}
                              </div>
                            </td>
                          </>
                        )}
                      </tr>
                    ))}
                    {(!rooms || rooms.length === 0) && (
                      <tr>
                        <td colSpan={6}>
                          <EmptyState
                            icon={DoorOpen}
                            heading="회의실이 없습니다"
                            description="위에서 첫 번째 회의실을 추가하세요."
                            className="py-8"
                          />
                        </td>
                      </tr>
                    )}
                  </tbody>
                </table>
              </div>
            </CardBody>
          </Card>
        </div>
      </PageTransition>
    </AdminGuard>
  )
}
