package com.now.nowbot.service.divingFishApiService.impl

import com.fasterxml.jackson.annotation.JsonProperty
import com.now.nowbot.config.LxnsConfig
import com.now.nowbot.dao.MaiDao
import com.now.nowbot.image.maimai.MaiAssets
import com.now.nowbot.image.remote.SafeRemoteImageSource
import com.now.nowbot.image.resource.RenderResourceMediaTypes
import com.now.nowbot.model.maimai.ChuAlias
import com.now.nowbot.model.maimai.ChuBestScore
import com.now.nowbot.model.maimai.ChuScore
import com.now.nowbot.model.maimai.ChuSong
import com.now.nowbot.service.divingFishApiService.ChunithmApiService
import com.now.nowbot.throwable.botRuntimeException.NetworkException
import com.now.nowbot.util.AsyncMethodExecutor
import com.now.nowbot.util.JacksonUtil
import com.now.nowbot.util.exchangeToBody
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CancellationException
import kotlin.text.Charsets.UTF_8

@Service
class ChunithmApiImpl(
    private val base: DivingFishBaseService,
    private val maiDao: MaiDao,
    private val remoteImages: SafeRemoteImageSource,
    private val lxnsConfig: LxnsConfig,
) : ChunithmApiService {
    private val path = base.chunithmPath!!
    private val covers = path.resolve("Cover")

    private data class ChunithmBestScoreQQBody(val qq: Long, val b50: Boolean)

    private data class ChunithmBestScoreNameBody(val username: String, val b50: Boolean)

    private data class ChunithmByVersionQQBody(val qq: Long, val version: List<String>)

    private data class ChunithmByVersionNameBody(
            val username: String,
            val version: List<String>
    )

    private data class ChunithmAliasResponseBody(
        @field:JsonProperty("aliases") val aliases: List<ChuAlias>
    )

    override fun getChunithmBest30Recent10(qq: Long): ChuBestScore {
        val b = ChunithmBestScoreQQBody(qq, true)

        return request { client ->
            client.post().uri("api/chunithmprober/query/player")
                .contentType(MediaType.APPLICATION_JSON)
                .body(b)
                .headers(base::insertJSONHeader)
                .exchangeToBody<ChuBestScore>()
        }
    }

    override fun getChunithmBest30Recent10(probername: String): ChuBestScore {
        val b = ChunithmBestScoreNameBody(probername, true)

        return request { client ->
            client.post().uri("api/chunithmprober/query/player")
                .contentType(MediaType.APPLICATION_JSON)
                .body(b)
                .headers(base::insertJSONHeader)
                .exchangeToBody<ChuBestScore>()
        }
    }

    override fun downloadChunithmCover(songID: Long, cacheOnly: Boolean) {
        val url = MaiAssets.chunithmCoverUrl(songID, lxnsConfig.assetHost) ?: return
        val file = covers.resolve("$songID.png")
        try {
            if (Files.isRegularFile(file)) {
                val header = Files.newInputStream(file).use { it.readNBytes(8) }
                if (RenderResourceMediaTypes.detect(header) == MediaType.IMAGE_PNG) return
            }
            val cover = if (cacheOnly) remoteImages.readCached(url) else remoteImages.read(url)
            if (cover == null || RenderResourceMediaTypes.detect(cover) != MediaType.IMAGE_PNG) return

            Files.createDirectories(covers)
            val temp = Files.createTempFile(covers, "$songID-", ".tmp")
            try {
                Files.write(temp, cover)
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(temp)
            }
        } catch (e: IOException) {
            log.info("chunithm: 保存封面 {} 失败: {}", songID, e.message)
        }
    }

    override fun getChunithmCover(songID: Long): ByteArray =
        localCover(songID) ?: getChunithmCoverFromAPI(songID)

    override fun getChunithmCoverFromAPI(songID: Long): ByteArray =
        MaiAssets.chunithmCoverUrl(songID, lxnsConfig.assetHost)?.let(remoteImages::read) ?: localCover(0L)
        ?: byteArrayOf()

    private fun localCover(songID: Long): ByteArray? = try {
        Files.readAllBytes(covers.resolve("$songID.png")).takeIf {
            RenderResourceMediaTypes.detect(it) == MediaType.IMAGE_PNG
        }
    } catch (_: IOException) {
        null
    }

    override fun getChunithmSongLibrary(): Map<Int, ChuSong> {
        // return getChunithmSongLibraryFromFile()

        return maiDao.getAllChuSong().associateBy { it.songID }
    }

    override fun getChunithmSong(songID: Long): ChuSong? {
        val o = maiDao.findChuSongByID(songID.toInt())
        insertChunithmAlias(o)
        return o
    }

    @Deprecated("请使用 From Database")
    private fun getChunithmSongLibraryFromFile(): Map<Int, ChuSong> {
        val song: List<ChuSong>

        if (isRegularFile("data-songs.json")) {
            song = parseFileList("data-songs.json")
        } else {
            log.info("中二节奏: 本地歌曲库不存在，获取 API 版本")
            song = JacksonUtil.parseObjectList(chunithmSongLibraryFromAPI)
        }

        return song.associateBy { it.songID }
    }

    override fun getChunithmAlias(songID: Long): ChuAlias? {
        return getChunithmAlias(songID.toInt())
    }

    override fun getChunithmAlias(songID: Int): ChuAlias? {
        return maiDao.getChuAliasByID(songID)
    }

    override fun getChunithmAliasLibrary(): Map<Int, List<String>>? {
        return maiDao.getAllChuAliases().associate { it.songID to it.alias }
    }

    override fun insertChunithmAlias(song: ChuSong?) {
        if (song != null) {
            song.alias = getChunithmAlias(song.songID)?.alias?.minByOrNull { it.length }
        }
    }

    override fun insertChunithmAlias(songs: List<ChuSong>?) {
        if (songs.isNullOrEmpty()) return

        val actions = songs.map {
            return@map AsyncMethodExecutor.Runnable {
                it.alias = getChunithmAlias(it.songID)?.alias?.minByOrNull { it.length }
            }

        }

        AsyncMethodExecutor.awaitRunnableExecute(actions)
    }

    override fun insertChunithmAliasForScore(scores: List<ChuScore>?) {
        if (scores.isNullOrEmpty()) return

        val actions = scores.map {
            return@map AsyncMethodExecutor.Runnable {
                it.alias = getChunithmAlias(it.songID)?.alias?.minByOrNull { it.length }
            }
        }

        AsyncMethodExecutor.awaitRunnableExecute(actions)
    }

    override fun insertChunithmAliasForScore(score: ChuScore?) {
        if (score != null) {
            score.alias = getChunithmAlias(score.songID)?.alias?.minByOrNull { it.length }
        }
    }

    override fun insertSongData(scores: List<ChuScore>) {
        val actions = scores.map {
            return@map AsyncMethodExecutor.Runnable {
                if (it.songID != 0L) {
                    val o = getChunithmSong(it.songID) ?: ChuSong()
                    insertSongData(it, o)
                }
            }
        }

        AsyncMethodExecutor.awaitRunnableExecute(actions)
    }

    override fun insertSongData(score: ChuScore, song: ChuSong) {
        score.artist = song.info.artist

        if (song.charts.size - 1 < score.index) return

        val chart = song.charts[score.index]
        score.charter = chart.charter
    }

    override fun insertPosition(scores: List<ChuScore>, isBest30: Boolean) {
        if (scores.isEmpty()) return

        for (i in scores.indices) {
            val s = scores[i]

            if (isBest30) {
                s.position = (i + 1)
            } else {
                s.position = (i + 31)
            }
        }
    }

    override fun updateChunithmSongLibraryDatabase() {
        val songs = JacksonUtil.parseObjectList<ChuSong>(chunithmSongLibraryFromAPI)

        for (s in songs) {
            maiDao.saveChuSong(s)
        }

        log.info("中二节奏: 歌曲数据库已更新")
    }

    override fun updateChunithmAliasLibraryDatabase() {
        val alias = JacksonUtil.parseObject<ChunithmAliasResponseBody>(chunithmAliasLibraryFromAPI)!!.aliases
        maiDao.saveChuAliases(alias)
        log.info("中二节奏: 外号数据库已更新")
    }

    @Deprecated("请使用 From Database")
    override fun updateChunithmSongLibraryFile() {
        saveFile(chunithmSongLibraryFromAPI, "data-fit.json", "统计")
    }

    private val chunithmSongLibraryFromAPI: String
        get() = request { client ->
            client.get().uri("api/chunithmprober/music_data")
                .exchangeToBody<String>()
        }

    private val chunithmAliasLibraryFromAPI: String
        get() = request { client ->
            client.get().uri("https://maimai.lxns.net/api/v0/chunithm/alias/list")
                .exchangeToBody<String>()
        }

    private inline fun <reified T> parseFile(fileName: String): T? {
        val file = path.resolve(fileName)
        try {
            val s = Files.readString(file)

            if (Files.isRegularFile(file)) {
                return JacksonUtil.parseObject<T>(s)
            } else {
                log.info("chunithm: 文件{}不存在", fileName)
                return null
            }
        } catch (e: IOException) {
            log.error("chunithm: 获取文件失败", e)
            return null
        }
    }

    private inline fun <reified T> parseFileList(fileName: String): List<T> {
        val file = path.resolve(fileName)
        try {
            val s = Files.readString(file)
            return JacksonUtil.parseObjectList<T>(s)
        } catch (e: IOException) {
            log.error("chunithm: 获取文件失败", e)
            return listOf()
        }
    }

    private fun saveFile(data: String, fileName: String, dictionaryName: String) {
        val file = path.resolve(fileName)

        try {
            if (isRegularFile(fileName)) {
                Files.writeString(file, data, UTF_8)
                log.info("chunithm: 已更新{}库", dictionaryName)
            } else if (Files.isWritable(path)) {
                Files.writeString(file, data, UTF_8)
                log.info("chunithm: 已保存{}库", dictionaryName)
            } else {
                log.info("chunithm: 未保存{}库", dictionaryName)
            }
        } catch (e: IOException) {
            log.error(String.format("chunithm: %s库保存失败", dictionaryName), e)
        }
    }

    private fun isRegularFile(fileName: String): Boolean {
        return Files.isRegularFile(path.resolve(fileName))
    }

    /**
     * 错误包装
     */
    @Throws(NetworkException::class)
    private fun <T : Any> request(request: (RestClient) -> T): T {
        return try {
            request(base.divingFishApiRestClient)
        } catch (e: HttpClientErrorException) {
            when (e.statusCode.value()) {
                400 -> throw NetworkException.DivingFishException.BadRequest()
                401 -> throw NetworkException.DivingFishException.Unauthorized()
                403 -> throw NetworkException.DivingFishException.Forbidden()
                408 -> throw NetworkException.DivingFishException.RequestTimeout()
                500 -> throw NetworkException.DivingFishException.InternalServerError()
                502 -> throw NetworkException.DivingFishException.BadGateway()
                else -> {
                    log.error("水鱼查分器：获取失败", e)
                    throw NetworkException.DivingFishException.Undefined(e)
                }
            }
        } catch (e: Exception) {
            if (e !is CancellationException && e !is NetworkException.DivingFishException) {
                log.error("水鱼查分器：获取失败", e)
                throw NetworkException.DivingFishException.Undefined(e)
            } else {
                throw e
            }
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(ChunithmApiImpl::class.java)

    }
}
