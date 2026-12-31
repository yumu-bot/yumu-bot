package com.now.nowbot.service

import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Service
import scorenl.Node
import scorenl.ScoreNL
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Service
class ScoreTranslationService {
    private val log = LoggerFactory.getLogger(javaClass)
    private val parser = lazy {
        val model = ClassPathResource("static/onnx/scorenl.onnx")
        if (model.isFile) return@lazy ScoreNL(model.file.toPath())

        // ScoreNL 只接受 Path, 构造时已将权重全部读入内存.
        val path = Files.createTempFile("scorenl-", ".onnx")
        try {
            model.inputStream.use { Files.copy(it, path, StandardCopyOption.REPLACE_EXISTING) }
            ScoreNL(path)
        } finally {
            Files.deleteIfExists(path)
        }
    }

    fun translate(text: String): String {
        if (text.isBlank()) return "用法: !by trans <成绩条件>, 例如 !by trans acc大于95且不要miss"
        if (text.length > 512) return "条件过长, 请缩短到 512 个字符以内."

        return try {
            parse(parser.value, text)
        } catch (e: Exception) {
            unavailable(e)
        } catch (e: LinkageError) {
            unavailable(e)
        }
    }

    private fun parse(parser: ScoreNL, text: String): String {
        val result = try {
            parser.parse(text)
        } catch (_: IllegalArgumentException) {
            return "无法完整解析条件, 请检查数值, 括号和连接词. 一次最多支持 16 个条件."
        }
        val preview = result.preview()
        if (preview.action() == "PREVIEW") return result.scoreIR()
        if (preview.action() == "CONFLICT") {
            return preview.ids().joinToString(", ", prefix = "以下条件相互冲突: ") { "\"${result.span(it).text()}\"" }
        }

        val id = preview.ids().first()
        val part = "\"${result.span(id).text()}\""
        val node = result.root().part(id)
        return when (preview.action()) {
            "UNSUPPORTED" -> "暂不支持 $part, 请改用单条成绩的筛选条件."
            "INVALID_VALUE" -> if (node?.field() == "acc") {
                "$part 的准确率无效, 请填写 0% 到 100% 之间的值."
            } else "$part 的取值无效, 请检查数值和单位."

            "ASK" -> when (node?.value()) {
                "MISSING_THRESHOLD" -> "请补充 $part 的具体值和比较方式, 例如 pp >= 300."
                "MISSING_OPERATOR", "AMBIGUOUS_COMPARISON" -> "请说明 $part 的比较方式, 例如大于, 等于或至少."
                "AMBIGUOUS_UNIT" -> "请明确 $part 的单位."
                "AMBIGUOUS_SCOPE" -> "请用括号明确 $part 适用于哪些分支."
                "AMBIGUOUS_NEGATION" -> "请说明 $part 是分别排除, 还是仅排除同时满足的情况."
                else -> "请明确 $part 指的是哪项成绩指标."
            }

            else -> "未能可靠解析条件, 请换一种说法."
        }
    }

    private fun Node.part(partID: Int): Node? =
        if (id() == partID) this else children().firstNotNullOfOrNull { it.part(partID) }

    private fun unavailable(e: Throwable): String {
        log.warn("ScoreNL 加载或推理失败", e)
        return "成绩条件转换暂时不可用, 请稍后重试."
    }

    @PreDestroy
    fun close() {
        if (parser.isInitialized()) parser.value.close()
    }
}
