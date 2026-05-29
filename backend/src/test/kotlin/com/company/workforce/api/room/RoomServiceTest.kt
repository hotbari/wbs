package com.company.workforce.api.room

import com.company.workforce.IntegrationTestBase
import com.company.workforce.api.common.NotFoundException
import com.company.workforce.api.room.dto.CreateRoomRequest
import com.company.workforce.api.room.dto.UpdateRoomRequest
import com.company.workforce.domain.room.MeetingRoomRepository
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.annotation.DirtiesContext

@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class RoomServiceTest : IntegrationTestBase() {

    @Autowired lateinit var service: RoomService
    @Autowired lateinit var repo: MeetingRoomRepository

    @BeforeEach
    fun setup() { repo.deleteAll() }

    @Test
    fun `create returns a stored room`() {
        val resp = service.create(CreateRoomRequest("A", 4, "loc", listOf("프로젝터")))
        assertEquals("A", resp.name)
        assertEquals(1, repo.findAll().size)
    }

    @Test
    fun `listActive excludes is_active=false`() {
        val a = service.create(CreateRoomRequest("A", 4))
        val b = service.create(CreateRoomRequest("B", 4))
        service.delete(b.id)
        val list = service.list(activeOnly = true)
        assertEquals(1, list.size)
        assertEquals(a.id, list[0].id)
    }

    @Test
    fun `delete sets is_active false (soft)`() {
        val room = service.create(CreateRoomRequest("A", 4))
        service.delete(room.id)
        assertFalse(repo.findById(room.id).orElseThrow().isActive)
    }

    @Test
    fun `update unknown id throws NotFound`() {
        assertThrows<NotFoundException> {
            service.update(java.util.UUID.randomUUID(), UpdateRoomRequest(name = "X"))
        }
    }
}
