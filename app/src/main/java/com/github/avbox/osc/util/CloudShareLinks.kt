package com.github.avbox.osc.util

import com.github.avbox.osc.bean.Movie
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.util.Locale

data class CloudShareLink(val url: String, val lineName: String)

object CloudShareLinks {
    private val webUrl = Regex("https?://[^\\s<>\\\"'\\\\$，。；（）()\\[\\]{}]+", RegexOption.IGNORE_CASE)
    private val jsonEscape = Regex("\\\\(?:u([0-9a-fA-F]{4})|([/\\\\\\\"]))")
    private val sharePath = Regex("/s/([A-Za-z0-9_-]+)/?")
    private val aliPath = Regex("/s/([A-Za-z0-9_-]+)(?:/folder/[A-Za-z0-9_-]+)?/?")
    private val tianyiPath = Regex("/t/([A-Za-z0-9]+)/?")
    private val mobileId = Regex("[A-Za-z0-9]+")
    private val shareId = Regex("[A-Fa-f0-9]{12}")
    private val fileId = Regex("[A-Fa-f0-9]{32}")
    private val extractionCode = Regex("[A-Za-z0-9]{4,8}")
    private val separateCode = Regex("(?:提取码|提取碼|访问码|訪問碼|密码|密碼|passcode|password|pwd)\\s*[:：=]?\\s*([A-Za-z0-9]{4,8})(?![A-Za-z0-9])", RegexOption.IGNORE_CASE)
    private val ucFlag = Regex("(?:^|[^a-z])uc(?:$|[^a-z])")
    private val queryKeys = setOf("pwd", "password", "passcode", "accesscode", "receive_code")

    private enum class Provider {
        QUARK, BAIDU, UC, ALI, XUNLEI, TIANYI, PAN115, PAN123, YIDONG,
    }

    private data class Share(val provider: Provider, val id: String, val url: String, val hasCode: Boolean)
    private data class Candidate(val share: Share, val lineName: String, val direct: Boolean)

    fun resolve(video: Movie.Video, requestId: String): List<CloudShareLink> {
        val candidates = LinkedHashMap<String, Candidate>()

        fun add(share: Share, lineName: String, direct: Boolean) {
            val key = "${share.provider}:${share.id}"
            val previous = candidates[key]
            if (previous == null || direct && !previous.direct || direct == previous.direct && share.hasCode && !previous.share.hasCode) {
                val name = if (previous != null && previous.lineName.isNotEmpty()) previous.lineName else lineName
                candidates[key] = Candidate(share, name, direct)
            } else if (previous.lineName.isEmpty() && lineName.isNotEmpty()) {
                candidates[key] = previous.copy(lineName = lineName)
            }
        }

        fun readLinks(raw: String?, lineName: String, codeHint: String? = null, expectedProvider: Provider? = null): Boolean {
            if (raw.isNullOrBlank() || !raw.contains("http", ignoreCase = true) && !raw.contains('%') && !raw.contains('\\')) return false
            val text = normalize(raw)
            var conflictingProvider = false
            val matches = webUrl.findAll(text).iterator()
            while (matches.hasNext()) {
                val match = matches.next()
                val end = match.range.last + 1
                var followingEnd = text.indexOf('\n', end).let { if (it < 0) text.length else it }
                val nextUrl = webUrl.find(text, end)
                if (nextUrl != null) followingEnd = minOf(followingEnd, nextUrl.range.first)
                val delimiter = text.indexOf('#', end)
                if (delimiter >= 0) followingEnd = minOf(followingEnd, delimiter)
                val following = text.substring(end, followingEnd)
                val localCode = separateCode.find(following)?.groupValues?.get(1)
                val share = parseUrl(match.value.trimEnd('.', ',', ';', ':', '!', '?'), localCode ?: codeHint) ?: continue
                if (expectedProvider != null && share.provider != expectedProvider) conflictingProvider = true
                add(share, lineName, true)
            }
            return conflictingProvider
        }

        readLinks(video.id, "")
        if (requestId != video.id) readLinks(requestId, "")
        readLinks(video.des, "")
        readLinks(video.note, "")
        val lines = video.urlBean?.infoList
        if (lines != null) {
            for (line in lines) {
                val name = line.flag.orEmpty()
                val provider = packedProvider(name)
                var conflictingProvider = readLinks(line.flag, name, expectedProvider = provider)
                val episodes = line.beanList
                if (!episodes.isNullOrEmpty()) {
                    for (episode in episodes) {
                        val episodeName = episode.name?.let(::normalize)
                        val hint = episodeName?.takeIf { !it.contains("http", ignoreCase = true) }?.let { separateCode.find(it)?.groupValues?.get(1) }
                        if (readLinks(episode.name, name, expectedProvider = provider)) conflictingProvider = true
                        if (readLinks(episode.url, name, hint, provider)) conflictingProvider = true
                    }
                    if (provider != null && !conflictingProvider) {
                        for (episode in episodes) {
                            val packed = restorePacked(episode.url, provider) ?: continue
                            add(packed, name, false)
                        }
                    }
                } else {
                    if (readLinks(line.urls, name, expectedProvider = provider)) conflictingProvider = true
                    if (provider != null && !conflictingProvider && !line.urls.isNullOrBlank()) {
                        readPackedEpisodes(line.urls.orEmpty(), provider) { add(it, name, false) }
                    }
                }
            }
        }
        if (candidates.size == 1) {
            var metadataCode: String? = null
            var ambiguousCode = false
            for (metadata in arrayOf(video.des, video.note)) {
                if (metadata.isNullOrBlank()) continue
                for (match in separateCode.findAll(normalize(metadata))) {
                    val code = match.groupValues[1]
                    if (metadataCode != null && metadataCode != code) ambiguousCode = true
                    metadataCode = code
                }
            }
            val candidate = candidates.values.first()
            if (!ambiguousCode && metadataCode != null && !candidate.share.hasCode) {
                val enriched = parseUrl(candidate.share.url, metadataCode)
                if (enriched != null) add(enriched, candidate.lineName, candidate.direct)
            }
        }
        val result = ArrayList<CloudShareLink>(candidates.size)
        for (candidate in candidates.values) result.add(CloudShareLink(candidate.share.url, candidate.lineName))
        return result
    }

    private fun packedProvider(flag: String): Provider? {
        val lower = flag.lowercase(Locale.ROOT)
        val quark = lower.contains("quark") || lower.contains("夸克") || lower.contains("誇克")
        val uc = ucFlag.containsMatchIn(lower)
        if (quark == uc) return null
        if (lower.contains("百度") || lower.contains("baidu") || lower.contains("阿里") || lower.contains("aliyun") || lower.contains("alipan") || lower.contains("迅雷") || lower.contains("xunlei") || lower.contains("天翼") || lower.contains("189") || lower.contains("115") || lower.contains("123")) return null
        return if (quark) Provider.QUARK else Provider.UC
    }

    private fun readPackedEpisodes(raw: String, provider: Provider, add: (Share) -> Unit) {
        val text = normalize(raw)
        var start = 0
        while (start < text.length) {
            val end = text.indexOf('#', start).let { if (it < 0) text.length else it }
            val episode = text.substring(start, end)
            val separator = episode.indexOf('$')
            val packed = restorePacked(if (separator < 0) episode else episode.substring(separator + 1), provider)
            if (packed != null) add(packed)
            start = end + 1
        }
    }

    private fun restorePacked(raw: String?, provider: Provider): Share? {
        if (raw.isNullOrBlank() || !raw.contains("++") && !raw.contains('%')) return null
        val text = if (raw.contains('%') || raw.contains('\\')) normalize(raw).trim() else raw.trim()
        val first = text.indexOf("++")
        if (first < 0 || !fileId.matches(text.substring(0, first))) return null
        val second = text.indexOf("++", first + 2)
        val third = if (second < 0) -1 else text.indexOf("++", second + 2)
        if (second <= first + 2 || third <= second + 2 || third + 2 >= text.length || text.indexOf("++", third + 2) >= 0) return null
        val id = text.substring(second + 2, third)
        if (!shareId.matches(id)) return null
        for (index in first + 2 until text.length) {
            val char = text[index]
            if (char.isWhitespace() || char == '$' || char == '#' || char == ':' || char == '<' || char == '>') return null
        }
        val host = if (provider == Provider.QUARK) "pan.quark.cn" else "drive.uc.cn"
        return Share(provider, id, "https://$host/s/$id", false)
    }

    private fun parseUrl(raw: String, codeHint: String?): Share? {
        if (raw.contains("++") || raw.contains('$') || raw.contains('@')) return null
        val uri = try {
            URI(raw)
        } catch (_: URISyntaxException) {
            return null
        }
        if (uri.userInfo != null || uri.port != -1) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val provider = when (host) {
            "pan.quark.cn" -> Provider.QUARK
            "pan.baidu.com" -> Provider.BAIDU
            "drive.uc.cn" -> Provider.UC
            "aliyundrive.com", "www.aliyundrive.com", "alipan.com", "www.alipan.com" -> Provider.ALI
            "pan.xunlei.com" -> Provider.XUNLEI
            "cloud.189.cn" -> Provider.TIANYI
            "115.com", "www.115.com" -> Provider.PAN115
            "123pan.com", "www.123pan.com", "123pan.cn", "www.123pan.cn", "123684.com", "www.123684.com", "123865.com", "www.123865.com", "123912.com", "www.123912.com" -> Provider.PAN123
            "caiyun.139.com" -> Provider.YIDONG
            else -> return null
        }
        val path = uri.rawPath.orEmpty()
        val query = uri.rawQuery.orEmpty()
        val id = when {
            provider == Provider.TIANYI && tianyiPath.matches(path) -> tianyiPath.matchEntire(path)?.groupValues?.get(1)
            provider == Provider.TIANYI && (path == "/web/share" || path == "/t") -> queryValue(query, "code")
            provider == Provider.BAIDU && path == "/share/init" -> queryValue(query, "surl")?.let { "1$it" }
            provider == Provider.YIDONG && path == "/m/i" -> query.takeIf { mobileId.matches(it) }
            provider == Provider.ALI -> aliPath.matchEntire(path)?.groupValues?.get(1)
            provider != Provider.TIANYI && provider != Provider.YIDONG -> sharePath.matchEntire(path)?.groupValues?.get(1)
            else -> null
        } ?: return null
        if (id.isEmpty() || !id.all { it.isLetterOrDigit() || it == '_' || it == '-' } || id.length > 128) return null
        val safeQuery = ArrayList<String>()
        if (provider == Provider.YIDONG) safeQuery.add(id)
        var hasCode = false
        for (part in query.split('&')) {
            val equals = part.indexOf('=')
            if (equals <= 0) continue
            val key = part.substring(0, equals).lowercase(Locale.ROOT)
            val value = part.substring(equals + 1)
            val shareIdentity = provider == Provider.TIANYI && key == "code" || provider == Provider.BAIDU && key == "surl"
            if (shareIdentity || key in queryKeys && extractionCode.matches(decode(value))) {
                safeQuery.add(part)
                if (!shareIdentity) hasCode = true
            }
        }
        val fragment = uri.rawFragment.orEmpty()
        var safeFragment = ""
        if (extractionCode.matches(decode(fragment))) {
            safeFragment = fragment
            hasCode = true
        } else {
            for (part in fragment.split('&')) {
                val equals = part.indexOf('=')
                if (equals <= 0) continue
                val key = part.substring(0, equals).lowercase(Locale.ROOT)
                if (key in queryKeys && extractionCode.matches(decode(part.substring(equals + 1)))) {
                    safeFragment += if (safeFragment.isEmpty()) part else "&$part"
                    hasCode = true
                }
            }
        }
        if (!hasCode && codeHint != null && extractionCode.matches(codeHint)) {
            val codeKey = when (provider) {
                Provider.PAN115 -> "password"
                Provider.TIANYI -> "accessCode"
                else -> "pwd"
            }
            safeQuery.add("$codeKey=$codeHint")
            hasCode = true
        }
        val url = buildString {
            append(uri.scheme.lowercase(Locale.ROOT)).append("://").append(host).append(path)
            if (safeQuery.isNotEmpty()) append('?').append(safeQuery.joinToString("&"))
            if (safeFragment.isNotEmpty()) append('#').append(safeFragment)
        }
        return Share(provider, id, url, hasCode)
    }

    private fun queryValue(query: String, key: String): String? {
        for (part in query.split('&')) {
            val equals = part.indexOf('=')
            if (equals > 0 && part.substring(0, equals).equals(key, ignoreCase = true)) return decode(part.substring(equals + 1))
        }
        return null
    }

    private fun normalize(raw: String): String {
        if (!raw.contains('\\') && !raw.contains('%') && !raw.contains("&amp;")) return raw
        var text = raw
        repeat(3) {
            if (text.contains('\\')) {
                text = jsonEscape.replace(text) { match ->
                    val unicode = match.groupValues[1]
                    if (unicode.isEmpty()) match.groupValues[2] else unicode.toInt(16).toChar().toString()
                }
            }
            text = text.replace("&amp;", "&")
            if (text.contains("https%3a", ignoreCase = true) || text.contains("http%3a", ignoreCase = true) || text.contains("%253a", ignoreCase = true) || text.contains("%2b%2b", ignoreCase = true)) {
                text = decode(text)
            } else if (!text.contains('\\')) {
                return text
            }
        }
        return text
    }

    private fun decode(text: String): String {
        if (!text.contains('%')) return text
        return try {
            URLDecoder.decode(text.replace("+", "%2B"), "UTF-8")
        } catch (_: IllegalArgumentException) {
            text
        }
    }
}
