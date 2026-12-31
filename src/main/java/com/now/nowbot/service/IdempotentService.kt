package com.now.nowbot.service

import com.now.nowbot.mapper.MessageDedupRepository
import org.springframework.stereotype.Service

@Service
class IdempotentService(private val repository: MessageDedupRepository) {
    fun executeIdempotent(messageID: String, botID: Long?, ttlSeconds: Long, action: () -> Unit): Boolean {
        if (repository.claim(messageID, botID, ttlSeconds) == 0) return false
        action()
        return true
    }
}
