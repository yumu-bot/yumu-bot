package com.now.nowbot.mapper

import com.now.nowbot.entity.Recoverable
import org.springframework.data.jpa.repository.JpaRepository

interface RecoverableRepository : JpaRepository<Recoverable, Long> {
    fun findAllByStatusIn(statuses: Collection<String>): List<Recoverable>

    fun findAllByStatus(status: String): List<Recoverable>

    fun findAllByNameAndStatusIn(name: String, statuses: Collection<String>): List<Recoverable>
}
