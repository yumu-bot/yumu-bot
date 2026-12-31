package com.now.nowbot.util.score.nl

import java.util.regex.Pattern

internal object Mods {
    const val CODE = "(?:nm|hd|hr|dt|nc|ht|ez)"
    val ACTIVE = setOf("HD", "HR", "DT", "NC", "HT", "EZ")
    val EXCLUDE =
        Pattern.compile("排除|除外|剔[除掉]|去掉|过滤掉|不要|不看|不接受|不允许|不(?:能|得|准|使)?用|不收|不留|不含|禁[止用]|非(?!空)|别给我|别[算收用带开]|拒绝|不是|就算了")
    val STRICT =
        Pattern.compile("(?:mods?|模组)[:=]|(?:只允许|只准|仅允许|只能|只可|白名单|限用|仅限|限开|单开|只开|只许)(?!带|有|包含)")
    private val MOD = Pattern.compile(CODE)
    private const val FRAME = "[^a-z0-9#<>=!/+,-]*"
    private val ITEMS = Pattern.compile(FRAME + "(" + CODE + "++(?:[/,+]" + CODE + "++)*)" + FRAME)
    private val ALIAS =
        Pattern.compile("(?i)(?<![a-z])(?:hidden|hard\\s*rock|double\\s*time|nightcore|half\\s*time|easy|no\\s*mods?)(?![a-z])|夜核|稳定版|裸打")
    private val EMPTY =
        Pattern.compile("(?:无|没(?:有|开过?|带|用|加)?|不带|不开|不加|不使用)(?:任何)?(?:mods?|模组)(?!限制)|(?:什么|一个|任何)(?:mods?|模组)[都也]没[开加带用]")
    private val JOINED = Pattern.compile("(?<!不)(?:可以?|允许|能)一起[开用]|选一个或两个|组合|混[搭用]|叠加|搭配")
    private val UNRANKED =
        Pattern.compile("不(?:能|会|可)?(?:计|算|给|加|获得|参与|支持|出|提供)|没有?|拿不到|unranked")
    private val POOL = Pattern.compile("组合|混搭|混用|搭配|随便搭|叠加|多选|一起[用开]|一起使用|模组池|选一个或两个")
    private val SINGLE =
        Pattern.compile("(?:不(?:可以?|能|要|许|准|允许)?|禁止)(?:组合|混[搭用]|搭配|叠加|一起[用开]|同时开)|单选|只开一个|(?<!至少)选一(?!个或)|其一")
    private val UNSUPPORTED_LIMIT =
        Pattern.compile("以外|之外|除了|(?:至少|至多|最多|最少|必须|只)(?:使用|选|开|有|带)?[两二三四五六七]|必须(?:叠加|组合|混搭|同时|一起)")

    fun aliases(raw: String): String {
        val text = ALIAS.matcher(raw).replaceAll { m ->
            when (Classifier.clean(m.group())) {
                "hidden" -> "HD"
                "hardrock" -> "HR"
                "doubletime" -> "DT"
                "nightcore", "夜核" -> "NC"
                "halftime" -> "HT"
                "easy" -> "EZ"
                "稳定版" -> "stable"
                else -> "NM"
            }
        }
        val compact = Classifier.clean(text)
        if (!isPolicy(compact) && EMPTY.matcher(compact).find()) return EMPTY.matcher(compact).replaceAll("nm")
        return text
    }

    fun isPolicy(text: String): Boolean =
        ("pp" in text || "表现分" in text || "ranked" in text) && ("mod" in text || "模组" in text)

    fun decode(id: Int, raw: String, action: String): Node {
        if ("不限" in raw || raw.matches(Regex(".*没有(?:mods?|模组)限制.*")))
            return Node.unknown(id, "mod", "AMBIGUOUS_COMPARISON")
        if (isPolicy(raw)) return policy(id, raw, action)
        var text = raw.replace('\u3001', ',')
        if ("nm/" in text || "/nm" in text) text = text.replace(Regex(",?nm也(?:算|行|可以)$"), "")
        if (',' in text) text = text.replace(Regex(",(?!$CODE)"), "")
        if (STRICT.matcher(text).find()) text = text.replace(Regex("(?<=$CODE)或(?:者)?(?=$CODE)"), "/")
        if (JOINED.matcher(text).find() || (SINGLE.matcher(text).find() && "一起" !in text)) {
            text = text.replace(Regex("(?<=$CODE)[和与或](?=$CODE)"), "/")
        }
        val explicit = "nm" in text || '/' in text || ',' in text || STRICT.matcher(text).find()
        if (explicit || (action == "MOD_POOL" && POOL.matcher(text).find() && "一起" !in text))
            return selection(id, text, action)
        return presence(id, text, action)
    }

    private fun policy(id: Int, text: String, action: String): Node {
        val rest = text.replace(Regex("mods?|pp|(?:un)?ranked"), "")
        if (rest.matches(Regex(".*[a-z0-9<>=!/+].*"))) return Node.unknown(id, "_", "UNSUPPORTED_FIELD")
        if (action != "PP_MODS" && action != "NO_PP_MODS") return Node.unknown(id, "mod", "AMBIGUOUS_COMPARISON")
        val outer = EXCLUDE.matcher(text)
        val reject = outer.find()
        if (reject && outer.find()) return Node.unknown(id, "mod", "AMBIGUOUS_NEGATION")
        val negative = reject != UNRANKED.matcher(outer.replaceAll("")).find()
        if (!reject && negative != (action == "NO_PP_MODS") && text.matches(Regex(".*[不没无非].*"))) {
            return Node.unknown(id, "mod", "AMBIGUOUS_NEGATION")
        }
        val policy = Node.atom("PP_MODS", id, "mod", "")
        return if (negative) Node.not(policy) else policy
    }

    private fun presence(id: Int, text: String, predicted: String): Node {
        val mods = mutableListOf<Node>()
        val m = MOD.matcher(text)
        while (m.find()) mods.add(Node.atom("HAS_MOD", id, "mod", m.group().uppercase()))
        if (mods.isEmpty() || m.replaceAll("").replace(Regex("mods?"), "").matches(Regex(".*[a-z0-9<>=].*")))
            return Node.unknown(id, "_", "UNSUPPORTED_FIELD")
        var action = predicted
        if (action == "MOD_ONE_OF" || action == "MOD_POOL") {
            if (EXCLUDE.matcher(text).find() || text.matches(Regex(".*[不没禁].*"))) {
                action = if (mods.size == 1) "NO_MOD" else "AMBIGUOUS_NEGATION"
            } else if (text.matches(Regex(".*(?:带|开|包含|使用|其他|别的|一起).*"))) action = "HAS_MOD"
            else return Node.unknown(id, "mod", "AMBIGUOUS_COMPARISON")
        }
        val together = Node.group("AND", mods)
        val neither = Node.group("AND", mods.map { Node.not(it) })
        if (mods.size > 1 && text.matches(Regex(".*(?:不(?:能|可|许|要)|别).*一起[开用].*"))) return Node.not(together)
        return when (action) {
            "HAS_MOD" -> together
            "NO_MOD" -> neither
            "NOT_ALL_MOD" -> Node.not(together)
            "AMBIGUOUS_NEGATION" -> if (mods.size == 1) neither else Node.choice(
                id,
                action,
                neither,
                Node.not(together)
            )

            else -> Node.unknown(id, "mod", "AMBIGUOUS_NEGATION")
        }
    }

    private fun selection(id: Int, text: String, action: String): Node {
        if (UNSUPPORTED_LIMIT.matcher(text).find()) return Node.unknown(id, "mod", "AMBIGUOUS_COMPARISON")
        val single = SINGLE.matcher(text).find()
        val pool = !single && POOL.matcher(text).find()
        val source = text.replace(Regex("(?:mods?|模组)(?:限制)?[:=]?"), "")
        val negative = EXCLUDE.matcher(SINGLE.matcher(source).replaceAll("")).find() || "不算" in source
        val list = ITEMS.matcher(source)
        if (!list.matches()) return Node.unknown(id, "_", "UNSUPPORTED_FIELD")
        val target = list.group(1).uppercase()
        if (target == "NM") {
            val empty = Node.atom("MOD_ONE_OF", id, "mod", "NM")
            return if (negative) Node.not(empty) else empty
        }
        if (negative || ("NM" in target && text.matches(Regex(".*(?:非空|至少[开选用带]?一).*"))))
            return Node.unknown(id, "mod", "AMBIGUOUS_NEGATION")
        if (action != "MOD_ONE_OF" && action != "MOD_POOL" && !pool && !single && !STRICT.matcher(text).find()) {
            return Node.unknown(id, "mod", "AMBIGUOUS_COMPARISON")
        }
        val options = linkedSetOf<String>()
        for (item in Pattern.compile(if (pool) "[/,+]" else "[/,]").split(target)) {
            val option = item.replace("+", "")
            if (!valid(option, pool)) return Node.unknown(id, "_", "UNSUPPORTED_FIELD")
            options.add(option)
        }
        return Node.atom(if (pool) "MOD_POOL" else "MOD_ONE_OF", id, "mod", options.joinToString(","))
    }

    fun valid(item: String, pool: Boolean): Boolean {
        if (item == "NM") return true
        if (item.isEmpty() || item.length % 2 != 0 || item.length > (if (pool) 2 else 6)) return false
        val seen = hashSetOf<String>()
        for (i in item.indices step 2) {
            val code = item.substring(i, i + 2)
            if (code !in ACTIVE || !seen.add(code)) return false
        }
        return !("HR" in seen && "EZ" in seen) && seen.count { it == "DT" || it == "NC" || it == "HT" } <= 1
    }
}
