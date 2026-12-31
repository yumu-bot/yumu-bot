package com.now.nowbot.service.divingFishApiService.impl

import com.now.nowbot.config.DivingFishConfig
import com.now.nowbot.config.FileConfig
import com.now.nowbot.image.resource.RenderResourceMediaTypes
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClient
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

@Service
class DivingFishBaseService(
    @param:Qualifier("divingFishApiRestClient") val divingFishApiRestClient: RestClient,
    fishConfig: DivingFishConfig,
    fileConfig: FileConfig
) {
    final val maimaiPath: Path? = Path.of(fileConfig.exportFile, fishConfig.maimai)

    final val chunithmPath: Path? = Path.of(fileConfig.exportFile, fishConfig.chunithm)

    internal fun saveCover(file: Path, load: () -> ByteArray?) {
        try {
            if (Files.isRegularFile(file)) {
                val header = Files.newInputStream(file).use { it.readNBytes(8) }
                if (RenderResourceMediaTypes.detect(header) == MediaType.IMAGE_PNG) return
            }
            val cover = load() ?: return
            if (RenderResourceMediaTypes.detect(cover) != MediaType.IMAGE_PNG) return

            Files.createDirectories(file.parent)
            val temp = Files.createTempFile(file.parent, "${file.fileName}-", ".tmp")
            try {
                Files.write(temp, cover)
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(temp)
            }
        } catch (e: IOException) {
            log.info("保存封面 {} 失败: {}", file, e.message)
        }
    }

    // 这里写 token 相关的
    init {
        if (fishConfig.token.isNotBlank()) {
            accessToken = fishConfig.token
        }
    }
    /*

    private lateinit var requestService: RequestService

    @PostConstruct fun init() {
        requestService = RequestService(divingFishApiRestClient, "diving-api-priority")
        Thread.startVirtualThread {
            requestService.runTask()
        }
    }

    @Throws(ExecutionException::class)
    fun <T> request(request: (RestClient) -> T): T {
        return requestService.request(request)
    }

     */

    fun hasToken(): Boolean {
        return accessToken.isNullOrBlank().not()
    }

    fun insertDeveloperHeader(headers: HttpHeaders?) {
        if (headers == null) return
        headers["Developer-Token"] = accessToken
    }

    fun insertJSONHeader(headers: HttpHeaders?) {
        if (headers == null) return
        headers["Content-Type"] = "application/json"
    }


    companion object {
        private val log = LoggerFactory.getLogger(DivingFishBaseService::class.java)
        private var accessToken: String? = null

    }
}
