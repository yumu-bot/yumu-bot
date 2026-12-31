package com.now.nowbot.util.score.nl

@ConsistentCopyVisibility
@JvmRecord
data class Node private constructor(
    val op: String, val id: Int, val field: String, val value: String, val children: List<Node>
) {
    constructor(op: String, id: Int, field: String, value: String, children: Collection<Node>) :
            this(op, id, field, value, java.util.List.copyOf(children))

    internal companion object {
        fun atom(op: String, id: Int, field: String, value: String) = Node(op, id, field, value, java.util.List.of())

        fun unknown(id: Int, field: String, reason: String) = atom("UNKNOWN", id, field, reason)

        fun not(child: Node) = Node("NOT", 0, "", "", java.util.List.of(child))

        fun group(op: String, children: List<Node>): Node {
            if (children.size == 1) return children[0]
            val flat = children.flatMap { if (it.op == op) it.children else listOf(it) }
            return Node(op, 0, "", "", java.util.List.copyOf(flat))
        }

        fun and(a: Node, b: Node) = group("AND", listOf(a, b))

        fun choice(id: Int, reason: String, local: Node, global: Node) =
            Node("CHOICE", id, "", reason, java.util.List.of(local, global))
    }

    internal fun uncertain(): Boolean = op == "UNKNOWN" || op == "CHOICE" || children.any { it.uncertain() }

    private fun unsupported(): Boolean =
        (op == "UNKNOWN" && value.startsWith("UNSUPPORTED_")) || children.any { it.unsupported() }

    fun scoreIR(): String = when {
        unsupported() -> "UNSUPPORTED $this"
        uncertain() -> "ASK $this"
        else -> "OK $this"
    }

    override fun toString(): String {
        val args = when (op) {
            "HAS_MOD", "MOD_ONE_OF", "MOD_POOL" -> "$id,$value"
            "PP_MODS" -> id.toString()
            "AND", "OR", "NOT" -> children.joinToString(",")
            "CHOICE" -> "$id,$value,${children[0]},${children[1]}"
            else -> "$id,$field,$value"
        }
        return "$op($args)"
    }
}
