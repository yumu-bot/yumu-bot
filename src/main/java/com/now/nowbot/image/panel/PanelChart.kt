package com.now.nowbot.image.panel

import com.microsoft.playwright.options.ScreenshotType
import com.now.nowbot.browser.HtmlRenderer
import com.now.nowbot.browser.ScreenshotOptions
import com.now.nowbot.browser.ViewportFit
import com.now.nowbot.image.draw.Templates
import com.now.nowbot.image.util.ColorArray
import com.now.nowbot.util.JacksonUtil

internal object PanelChart {
    private val template by lazy {
        val library = Templates.read("Chart/lib.js").replace("</script", "<\\/script", ignoreCase = true)
        Templates.read("Chart/performance.html")
            .replace("""<script src="lib.js"></script>""", "<script>$library\n</script>")
    }

    fun render(charts: List<*>, renderer: HtmlRenderer): ByteArray {
        require(charts.size in 1..2) { "Chart 需要 1-2 组数据" }
        val data = JacksonUtil.mapper.convertValue(charts, List::class.java)
        val ids = mutableSetOf<Long>()
        var mode: Int? = null
        var metrics: Pair<String, String>? = null
        val normalized = data.map { item ->
            require(item is Map<*, *>) { "Chart 数据无效" }
            val user = item["user"]
            require(user is Map<*, *> && user["username"] is String) { "Chart 用户无效" }
            val id = number(user["id"])
            require(id in 1.0..9007199254740991.0 && id % 1 == 0.0 && ids.add(id.toLong())) { "Chart 用户 ID 无效或重复" }
            val current = number(item["mode"])
            require(current in 0.0..3.0 && current % 1 == 0.0 && (mode == null || mode == current.toInt())) { "Chart 模式无效或不一致" }
            mode = current.toInt()
            val points = item["points"]
            require(points is List<*>) { "Chart 缺少数据点列表" }
            for (point in points) {
                require(point is Map<*, *>) { "Chart 数据点无效" }
                number(point["x"])
                number(point["y"])
            }
            val x = axis(item["xAxis"] ?: item["x_axis"], points.isEmpty())
            val y = axis(item["yAxis"] ?: item["y_axis"], points.isEmpty())
            if (x != null && y != null) {
                val pair = (x["metric"] as String) to (y["metric"] as String)
                require(metrics == null || metrics == pair) { "Chart 指标不一致" }
                metrics = pair
            }
            mapOf(
                "user" to user, "mode" to mode, "points" to points, "xAxis" to x, "yAxis" to y,
                "originalPointCount" to (item["originalPointCount"] ?: item["original_point_count"]),
            )
        }
        val json = JacksonUtil.mapper.writeValueAsString(listOf(normalized)).replace("<", "\\u003c")
        val bootstrap = """<script>
            window.__RENDER_READY__ = (async () => {
                window.render($json, ['${ColorArray.blue[1]}', '${ColorArray.red[0]}']);
                while (window.renderReady !== true) await new Promise(requestAnimationFrame);
            })();
        </script>"""
        val bodyEnd = template.lastIndexOf("</body>")
        check(bodyEnd >= 0) { "Chart 模板缺少 body 结束标签" }
        return renderer.render(
            template.replaceRange(bodyEnd, bodyEnd, bootstrap),
            ScreenshotOptions(width = 956, height = 720, format = ScreenshotType.PNG, viewportFit = ViewportFit.BODY_HEIGHT),
        )
    }

    private fun number(value: Any?): Double {
        require(value is Number && value.toDouble().isFinite()) { "Chart 需要有限数值" }
        return value.toDouble()
    }

    private fun axis(value: Any?, empty: Boolean): Map<*, *>? {
        if (empty && value == null) return null
        require(value is Map<*, *> && value["metric"] is String && number(value["min"]) <= number(value["max"])) {
            "Chart 坐标轴无效"
        }
        return value
    }
}
