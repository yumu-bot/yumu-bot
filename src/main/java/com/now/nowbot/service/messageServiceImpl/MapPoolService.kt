package com.now.nowbot.service.messageServiceImpl

import tools.jackson.databind.JsonNode
import com.now.nowbot.config.BeatmapMirrorConfig
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.mappool.now.Pool
import com.now.nowbot.model.mappool.old.MapPoolDto
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.messageServiceImpl.MapPoolService.PoolParam
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuCalculateApiService
import com.now.nowbot.throwable.TipsException
import com.now.nowbot.util.AsyncMessageUtil
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.InstructionUtil
import com.now.nowbot.util.JacksonUtil
import com.now.nowbot.util.command.FLAG_NAME
import com.now.nowbot.util.exchangeToBody
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient
import org.springframework.web.util.UriComponentsBuilder

@Service("MAP_POOL")
class MapPoolService(
    private val imageService: ImageService,
    private val beatmapApiService: OsuBeatmapApiService,
    private val calculateApiService: OsuCalculateApiService,
    @field:Qualifier("restClient")
    private val restClient: RestClient,
    beatmapMirrorConfig: BeatmapMirrorConfig
) : MessageService<PoolParam> {
    private val url = beatmapMirrorConfig.url
    private val token = beatmapMirrorConfig.token

    data class PoolParam(val id: Int, val name: String?, val mode: OsuMode)

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.MAP_POOL.matcher(messageText).find()
    }

    @Throws(TipsException::class)
    override fun beforeHandle(
        event: MessageEvent,
        messageText: String,
        data: DataValue<PoolParam>,
    ): Boolean {
        val m = Instruction.MAP_POOL.matcher(messageText)
        if (!m.find()) return false

        val name: String? = m.group(FLAG_NAME)
        val mode = InstructionUtil.getMode(m).data!!

        if (name.isNullOrBlank()) {
            throw TipsException("请输入正确的图池名称！")
        }

        val id = name.toIntOrNull()

        if (id != null) {
            data.value = PoolParam(id, null, mode)
        } else {
            data.value = PoolParam(0, name, mode)
        }

        return true
    }

    @Throws(Throwable::class)
    override fun handleMessage(event: MessageEvent, param: PoolParam): ServiceCallStatistic? {
        if (param.name.isNullOrBlank().not()) {
            val result = searchByName(param.name)
            if (result.isEmpty()) throw TipsException("未找到名称包含 ${param.name} 的图池")

            if (result.size == 1) {
                event.replyAsync(MapPoolDto(result.first(), beatmapApiService, calculateApiService), param.mode)
            } else {
                val sb = StringBuilder("查到了多个图池, 请确认结果:\n")
                for (i in result.indices) {
                    sb.append(i + 1).append(": ").append(result[i].name).append('\n')
                }
                sb.append("p.s. 请直接发送选项对应的数字")

                val image2 = imageService.getPanelAlpha(sb)
                event.replyAsync(image2)

                val lock = AsyncMessageUtil.getLock(event)
                val newEvent = lock.await()

                val n: Int = (newEvent ?: throw TipsException("输入超时"))
                    .rawMessage.toIntOrNull() ?: throw TipsException("输入错误")

                if (n !in 1..result.size) throw TipsException("输入错误")

                event.replyAsync(MapPoolDto(result[n - 1], beatmapApiService, calculateApiService), param.mode)
            }
        } else {
            val pool = searchByID(param.id) ?: throw TipsException("未找到id为 ${param.id} 的图池")

            event.replyAsync(MapPoolDto(pool, beatmapApiService, calculateApiService), param.mode)
        }

        return ServiceCallStatistic.building(event)
    }

    private fun MessageEvent.replyAsync(data: MapPoolDto, mode: OsuMode) {
        // 图池面板直接传 beatmap，这里给这些谱面所属的谱面集挂上别名
        beatmapApiService.applyAliasForBeatmaps(data.modPools.flatMap { it.beatmaps })

        val body = mapOf("pool" to data, "mode" to mode.shortName)

        val image = imageService.getPanel(body, "H")

        this.replyAsync(image)
    }

    fun searchByName(name: String): List<Pool> {
        if (url == null) return emptyList()

        val node = restClient.get().uri {
            UriComponentsBuilder.fromUriString(url).path("/api/public/searchPool").queryParam("poolName", name).build()
                .toUri()
        }.headers {
            it.add("AuthorizationX", token)
        }.exchangeToBody<JsonNode>()

        return JacksonUtil.parseObjectList(node["data"])
    }

    fun searchByID(id: Int): Pool? {
        if (url == null) return null

        return try {
            val json = restClient
                .get()
                .uri {
                    UriComponentsBuilder
                        .fromUriString(url)
                        .path("/api/public/searchPool")
                        .queryParam("poolId", id)
                        .build()
                        .toUri()
                }
                .headers {
                    it.add("AuthorizationX", token)
                }
                .exchangeToBody<JsonNode>()
            return if (json.has("data")) {
                JacksonUtil.parseObject<Pool>(json["data"])
            } else {
                null
            }
        } catch (_: HttpClientErrorException.NotFound) {
            null
        }
    }

//    companion object {
//        private val log: Logger = LoggerFactory.getLogger(MapPoolService::class.java)
//    }
}
