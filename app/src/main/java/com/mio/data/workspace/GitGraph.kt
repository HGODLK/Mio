package com.mio.data.workspace

internal data class CommitNode(
    val id: String, val parents: List<String>, val author: String, val email: String,
    val time: Long, val subject: String, val message: String, val labels: List<String> = emptyList(),
) { val short get() = id.take(7) }

/** 一行提交图。[top] 从上方汇入节点，[through] 直接穿过，[bottom] 由节点通往父提交。 */
internal data class GraphRow(val lane: Int, val top: List<Int>, val through: List<Int>, val bottom: List<Int>)

/** 输入必须是子提交在前的拓扑顺序；父提交不在本页时线条继续向下。 */
internal fun layoutGraph(commits: List<CommitNode>): List<GraphRow> {
    val lanes = ArrayList<String?>()
    fun free(): Int = lanes.indexOf(null).takeIf { it >= 0 } ?: lanes.size.also { lanes.add(null) }
    return commits.map { commit ->
        val top = lanes.indices.filter { lanes[it] == commit.id }
        val lane = top.firstOrNull() ?: free()
        val through = lanes.indices.filter { lanes[it] != null && it !in top }
        top.forEach { lanes[it] = null }
        val bottom = commit.parents.mapIndexed { index, parent ->
            val existing = lanes.indexOf(parent)
            if (existing >= 0) existing else (if (index == 0) lane else free()).also { lanes[it] = parent }
        }.distinct()
        GraphRow(lane, top, through, bottom)
    }
}
