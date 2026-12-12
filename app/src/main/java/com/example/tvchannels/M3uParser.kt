package com.example.tvchannels

/** توحيد النص العربي للبحث: إزالة التشكيل وتوحيد الهمزات والتاء المربوطة. */
fun normalize(s: String): String {
    val sb = StringBuilder(s.length)
    for (c in s.lowercase()) {
        when {
            c in 'ً'..'ٟ' || c == 'ـ' -> Unit
            c == 'أ' || c == 'إ' || c == 'آ' -> sb.append('ا')
            c == 'ة' -> sb.append('ه')
            c == 'ى' -> sb.append('ي')
            else -> sb.append(c)
        }
    }
    return sb.toString().trim()
}

data class Channel(
    val name: String,
    val url: String,
    val logo: String?,
    val group: String,
    val referrer: String? = null,
    val userAgent: String? = null,
    /** رمز الدولة بحرفين كبيرين (مثل SA) أو فارغ إن لم يُعرف. */
    val country: String = ""
) {
    val norm: String = normalize(name)
}

object M3uParser {
    private val attrRegex = Regex("""([\w-]+)="([^"]*)"""")

    /** معرّف القناة في قوائم iptv-org يحمل رمز الدولة، مثل: AlJazeera.qa@SD */
    private fun countryOf(tvgId: String?): String {
        val id = tvgId ?: return ""
        val tail = id.substringAfterLast('.', "").substringBefore('@')
        if (tail.length != 2 || !tail.all { it.isLetter() }) return ""
        val up = tail.uppercase()
        return if (up == "UK") "GB" else up
    }

    fun parse(text: String): List<Channel> {
        val result = ArrayList<Channel>()
        var name: String? = null
        var logo: String? = null
        var group = "أخرى"
        var country = ""
        var referrer: String? = null
        var userAgent: String? = null

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val attrs = attrRegex.findAll(line).associate { it.groupValues[1] to it.groupValues[2] }
                    logo = attrs["tvg-logo"]?.takeIf { it.isNotBlank() }
                    group = attrs["group-title"]?.takeIf { it.isNotBlank() } ?: "أخرى"
                    country = countryOf(attrs["tvg-id"])
                    val lastQuote = line.lastIndexOf('"')
                    val comma = line.indexOf(',', if (lastQuote >= 0) lastQuote else 0)
                    name = if (comma >= 0) line.substring(comma + 1).trim() else null
                }
                line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                    val opt = line.substringAfter(':')
                    val key = opt.substringBefore('=').trim().lowercase()
                    val value = opt.substringAfter('=', "").trim().trim('"')
                    when (key) {
                        "http-referrer", "http-referer" -> referrer = value.ifBlank { null }
                        "http-user-agent" -> userAgent = value.ifBlank { null }
                    }
                }
                line.startsWith("#") -> Unit
                else -> {
                    val n = name
                    if (n != null && (line.startsWith("http://") || line.startsWith("https://"))) {
                        result.add(Channel(n.ifBlank { "قناة" }, line, logo, group, referrer, userAgent, country))
                    }
                    name = null
                    logo = null
                    group = "أخرى"
                    country = ""
                    referrer = null
                    userAgent = null
                }
            }
        }
        // إزالة التكرار: الرابط المكرر يسبب انهيار القوائم
        return result.distinctBy { it.url }
    }
}
