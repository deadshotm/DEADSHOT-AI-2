package com.deadshot.ai.core.workflow

import org.json.JSONObject

data class TopicIdea(val title: String, val hook: String, val angle: String)

/** Parses bounded topic ideation output without treating it as live market research. */
object TopicIdeaParser {
    fun parse(raw: String): List<TopicIdea> {
        val first = raw.indexOf('{')
        val last = raw.lastIndexOf('}')
        require(first >= 0 && last > first) { "Topic response did not contain a JSON object." }
        val json = JSONObject(raw.substring(first, last + 1))
        val keys = mutableSetOf<String>()
        val iterator = json.keys()
        while (iterator.hasNext()) keys += iterator.next()
        require(keys == setOf("topics")) { "Topic response contained unsupported fields." }
        val array = json.optJSONArray("topics") ?: throw IllegalArgumentException("Topic ideas must be an array.")
        require(array.length() in 3..5) { "Topic discovery must return between three and five ideas." }
        val ideas = mutableListOf<TopicIdea>()
        val seen = mutableSetOf<String>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index)
                ?: throw IllegalArgumentException("Topic idea $index is not an object.")
            val title = item.optString("title").trim()
            val hook = item.optString("hook").trim()
            val angle = item.optString("angle").trim()
            require(title.isNotBlank() && title.length <= 120) { "Topic idea $index has an invalid title." }
            require(hook.isNotBlank() && hook.length <= 260) { "Topic idea $index has an invalid hook." }
            require(angle.isNotBlank() && angle.length <= 320) { "Topic idea $index has an invalid angle." }
            require(seen.add(title.lowercase())) { "Topic discovery returned a duplicate title." }
            ideas += TopicIdea(title, hook, angle)
        }
        return ideas
    }
}
