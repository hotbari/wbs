package com.company.workforce

import com.company.workforce.domain.skill.EmployeeSkillRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest

/**
 * 엔티티 매핑이 Flyway 가 만든 실제 스키마와 맞는지 확인한다.
 *
 * 다른 통합 테스트는 ddl-auto 를 none 으로 두기 때문에 매핑이 어긋나도 통과한다.
 * 운영 프로파일은 validate 라서, 어긋나면 애플리케이션이 아예 기동하지 않는다.
 * 그 차이를 테스트로 덮는다.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["spring.jpa.hibernate.ddl-auto=validate"]
)
class SchemaValidationTest : IntegrationTestBase() {

    @Autowired lateinit var employeeSkillRepository: EmployeeSkillRepository

    @Test
    fun `entity mappings validate against the migrated schema`() {
        assertThat(employeeSkillRepository.count()).isNotNegative()
    }
}
