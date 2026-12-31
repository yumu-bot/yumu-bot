package com.now.nowbot.cache

import com.now.nowbot.mapper.CaptchaRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom

@Service
class CaptchaProvider(private val repository: CaptchaRepository) {
    private val random = SecureRandom()

    @Transactional
    fun generateCaptcha(userID: Long): String {
        repository.lockUser(userID)
        repeat(32) {
            val code = (100000 + random.nextInt(900000)).toString()
            if (repository.issue(code, userID) == 1) {
                repository.invalidateOthers(userID, code)
                return code
            }
        }
        error("无法分配可用验证码")
    }

    @Transactional
    fun verifyCaptcha(code: String): Long? = repository.consume(code)

    fun getUsedCaptchaUserID(code: String): Long? = repository.findUsedUserID(code)
}
