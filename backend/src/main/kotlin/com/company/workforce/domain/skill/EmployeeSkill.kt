package com.company.workforce.domain.skill

import jakarta.persistence.*
import org.hibernate.annotations.JdbcType
import org.hibernate.dialect.PostgreSQLEnumJdbcType
import java.util.UUID

@Entity
@Table(name = "employee_skills")
class EmployeeSkill(
    @Id val id: UUID = UUID.randomUUID(),
    val employeeId: UUID,
    val skillId: UUID,
    @Enumerated(EnumType.STRING)
    @JdbcType(PostgreSQLEnumJdbcType::class)
    // DB 의 enum 타입 이름은 proficiency_level 이다. 적어 두지 않으면 Hibernate 가
    // 코틀린 enum 이름을 따 proficiency 타입을 기대해 ddl-auto=validate 에서 기동이 막힌다.
    @Column(columnDefinition = "proficiency_level")
    var proficiency: Proficiency,
    var certified: Boolean = false,
    var note: String? = null
)
