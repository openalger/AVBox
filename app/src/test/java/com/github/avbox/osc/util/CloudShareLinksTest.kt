package com.github.avbox.osc.util

import com.github.avbox.osc.bean.Movie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

class CloudShareLinksTest {
    private val fileId = "0123456789abcdef0123456789abcdef"
    private val quarkId = "12ab34cd56ef"
    private val ucId = "ab12cd34ef56"

    @Test
    fun directQuarkBaiduAndUcLinksKeepExtractionCodes() {
        val urls = listOf(
            "https://pan.quark.cn/s/$quarkId?pwd=a1b2",
            "https://pan.baidu.com/s/1AbCdEf?pwd=c3d4",
            "https://drive.uc.cn/s/$ucId?password=e5f6",
            "https://pan.baidu.com/share/init?surl=AbCdEf&pwd=g7h8",
            "https://pan.quark.cn/s/$quarkId#j9k0",
            "https://drive.uc.cn/s/$ucId#pwd=m1n2",
            "https://pan.quark.cn/s/$quarkId?pwd=%61%31b2",
        )
        for (url in urls) {
            assertEquals(url, CloudShareLinks.resolve(Movie.Video().apply { id = url }, "film-1").single().url)
        }
    }

    @Test
    fun otherEstablishedProvidersReturnPublicShareUrls() {
        val urls = listOf(
            "https://www.alipan.com/s/abc123/folder/folder1?pwd=a1b2",
            "https://www.aliyundrive.com/s/abc123",
            "https://pan.xunlei.com/s/abc123?pwd=a1b2",
            "https://cloud.189.cn/t/abc123?accessCode=a1b2",
            "https://cloud.189.cn/web/share?code=abc123&accessCode=a1b2",
            "https://115.com/s/abc123?password=a1b2",
            "https://www.123pan.com/s/abc123?pwd=a1b2",
            "https://www.123684.com/s/abc123",
            "https://caiyun.139.com/m/i?abc123",
        )
        for (url in urls) {
            assertEquals(url, CloudShareLinks.resolve(Movie.Video().apply { id = url }, "film-1").single().url)
        }
    }

    @Test
    fun scansOriginalDetailIdRequestIdDescriptionAndNoteWithoutMutatingThem() {
        val quark = "https://pan.quark.cn/s/$quarkId"
        val uc = "https://drive.uc.cn/s/$ucId"
        val baidu = "https://pan.baidu.com/s/1AbCdEf"
        val ali = "https://www.alipan.com/s/abc123"
        val video = Movie.Video().apply {
            id = quark
            des = "分享：$baidu"
            note = ali
        }
        assertEquals(listOf(quark, uc, baidu, ali), CloudShareLinks.resolve(video, uc).map { it.url })
        assertEquals(quark, video.id)
        assertEquals("分享：$baidu", video.des)
    }

    @Test
    fun decodesJsonEscapedUnicodeAndPercentEncodedLinks() {
        val url = "https://pan.quark.cn/s/$quarkId?pwd=a1b2"
        val escaped = url.replace("/", "\\/")
        val unicode = url.replace(":", "\\u003a").replace("/", "\\u002f")
        val encoded = URLEncoder.encode(url, "UTF-8")
        for (raw in listOf("{\"url\":\"$escaped\"}", unicode, encoded, URLEncoder.encode(encoded, "UTF-8"))) {
            assertEquals(url, CloudShareLinks.resolve(Movie.Video().apply { id = raw }, "film-1").single().url)
        }
    }

    @Test
    fun normalizesHtmlEscapesAndPreservesEncodedPassword() {
        val video = Movie.Video().apply {
            des = "https://pan.baidu.com/share/init?surl=AbCdEf&amp;pwd=%61%31b2"
        }
        assertEquals(
            "https://pan.baidu.com/share/init?surl=AbCdEf&pwd=%61%31b2",
            CloudShareLinks.resolve(video, "film-1").single().url,
        )
    }

    @Test
    fun associatesSeparateCodesWithTheirOwnShare() {
        val video = Movie.Video().apply {
            des = "https://pan.quark.cn/s/$quarkId 提取码 a1b2\nhttps://pan.baidu.com/s/1AbCdEf 提取碼：c3d4"
        }
        assertEquals(
            listOf("https://pan.quark.cn/s/$quarkId?pwd=a1b2", "https://pan.baidu.com/s/1AbCdEf?pwd=c3d4"),
            CloudShareLinks.resolve(video, "film-1").map { it.url },
        )
    }

    @Test
    fun episodeNameCodeIsPreservedEvenWhenRawUrlsRepeatTheSameLink() {
        val url = "https://pan.quark.cn/s/$quarkId"
        val line = line("Quark", url).apply {
            urls = url
            beanList = mutableListOf(Movie.Video.UrlBean.UrlInfo.InfoBean("提取码：a1b2", url))
        }
        assertEquals("$url?pwd=a1b2", CloudShareLinks.resolve(video(line), "film-1").single().url)
    }

    @Test
    fun singleShareCanUseAnUnambiguousMetadataCode() {
        val video = video(line("UC", packed(ucId))).apply { note = "提取码：a1b2" }
        assertEquals("https://drive.uc.cn/s/$ucId?pwd=a1b2", CloudShareLinks.resolve(video, "film-1").single().url)
    }

    @Test
    fun doesNotGuessWhichShareAnUnattachedCodeBelongsTo() {
        val video = video(line("Quark", packed(quarkId)), line("UC", packed(ucId))).apply {
            note = "提取码：a1b2"
        }
        assertEquals(
            listOf("https://pan.quark.cn/s/$quarkId", "https://drive.uc.cn/s/$ucId"),
            CloudShareLinks.resolve(video, "film-1").map { it.url },
        )
    }

    @Test
    fun conflictingMetadataCodesAreNotGuessed() {
        val video = video(line("Quark", packed(quarkId))).apply {
            des = "提取码：a1b2"
            note = "提取码：c3d4"
        }
        assertEquals("https://pan.quark.cn/s/$quarkId", CloudShareLinks.resolve(video, "film-1").single().url)
    }

    @Test
    fun duplicateQualitiesAndEpisodesCollapseToOneShareWithTheProvidedCode() {
        val url = "https://pan.quark.cn/s/$quarkId"
        val video = video(line("Quark 1080P", packed(quarkId), packed(quarkId)), line("Quark 4K", "$url?pwd=a1b2"))
        assertEquals(listOf(CloudShareLink("$url?pwd=a1b2", "Quark 1080P")), CloudShareLinks.resolve(video, "film-1"))
    }

    @Test
    fun independentSharesKeepSourceOrderAndLineNames() {
        val video = video(
            line("UC", packed(ucId)),
            line("Quark", packed(quarkId)),
            line("百度", "https://pan.baidu.com/s/1AbCdEf?pwd=a1b2"),
        )
        assertEquals(
            listOf(
                CloudShareLink("https://drive.uc.cn/s/$ucId", "UC"),
                CloudShareLink("https://pan.quark.cn/s/$quarkId", "Quark"),
                CloudShareLink("https://pan.baidu.com/s/1AbCdEf?pwd=a1b2", "百度"),
            ),
            CloudShareLinks.resolve(video, "film-1"),
        )
    }

    @Test
    fun restoresVerifiedQuarkAndUcPackedIdsWithoutExposingTokens() {
        val video = video(line("夸克", packed(quarkId)), line("UC网盘", packed(ucId)))
        assertEquals(
            listOf("https://pan.quark.cn/s/$quarkId", "https://drive.uc.cn/s/$ucId"),
            CloudShareLinks.resolve(video, "film-1").map { it.url },
        )
    }

    @Test
    fun acceptsNumericShareIdsOnlyInsideTheVerifiedPackedStructure() {
        val id = "123456789012"
        assertEquals("https://pan.quark.cn/s/$id", CloudShareLinks.resolve(video(line("Quark", packed(id))), "film-1").single().url)
        assertTrue(CloudShareLinks.resolve(video(line("Quark", id)), id).isEmpty())
    }

    @Test
    fun restoresPercentEncodedPackedIds() {
        val video = video(line("UC", URLEncoder.encode(packed(ucId), "UTF-8")))
        assertEquals("https://drive.uc.cn/s/$ucId", CloudShareLinks.resolve(video, "film-1").single().url)
    }

    @Test
    fun rawTvboxEpisodeListsAreParsedWhenBeanListIsAbsent() {
        val line = Movie.Video.UrlBean.UrlInfo().apply {
            flag = "Quark"
            urls = "1080P\$${packed(quarkId)}#4K\$${packed(quarkId)}"
        }
        assertEquals(listOf(CloudShareLink("https://pan.quark.cn/s/$quarkId", "Quark")), CloudShareLinks.resolve(video(line), "film-1"))
    }

    @Test
    fun contradictingDirectProviderPreventsAnyPackedReconstructionForTheLine() {
        val baidu = "https://pan.baidu.com/s/1AbCdEf"
        assertEquals(listOf(CloudShareLink(baidu, "Quark")), CloudShareLinks.resolve(video(line("Quark", packed(quarkId), baidu)), "film-1"))
    }

    @Test
    fun ambiguousOrUnknownProviderLabelsDoNotTurnOpaqueIdsIntoUrls() {
        for (flag in listOf("UC Quark", "夸克百度", "网盘", "普通线路")) {
            assertTrue(CloudShareLinks.resolve(video(line(flag, packed(quarkId))), "film-1").isEmpty())
        }
    }

    @Test
    fun malformedAndTokenOnlyPackedIdsAreRejected() {
        val invalid = listOf(
            "file-token++$quarkId++share-token",
            "$fileId++++$quarkId++share-token",
            "$fileId++file-token++short++share-token",
            "$fileId++file-token++$quarkId++",
            "$fileId++file-token++$quarkId++share-token++extra",
            "$fileId++file-token++$quarkId++share token",
        )
        for (raw in invalid) {
            assertTrue(raw, CloudShareLinks.resolve(video(line("Quark", raw)), "film-1").isEmpty())
        }
    }

    @Test
    fun publicSharesDoNotLeakAuthorizationOrTrackingParameters() {
        val video = Movie.Video().apply {
            id = "https://pan.quark.cn/s/$quarkId?stoken=secret&pwd=a1b2&access_token=secret&from=app"
        }
        assertEquals("https://pan.quark.cn/s/$quarkId?pwd=a1b2", CloudShareLinks.resolve(video, "film-1").single().url)
    }

    @Test
    fun ordinaryStreamsProxiesAndMalformedShareAddressesAreNotCopyTargets() {
        val urls = listOf(
            "https://video.example/movie.m3u8",
            "http://127.0.0.1:9978/proxy?url=https://pan.quark.cn/s/$quarkId",
            "https://drive-pc.quark.cn/1/clouddrive/share/sharepage/detail?pwd_id=$quarkId&stoken=secret",
            "https://pan.quark.cn/s/movie.m3u8",
            "https://pan.quark.cn.evil.example/s/$quarkId",
            "https://pan.quark.cn@evil.example/s/$quarkId",
            "https://pan.quark.cn:9978/s/$quarkId",
            "https://pan.quark.cn/s/$quarkId?pwd=%ZZ",
            "content://media/video/1",
            "file:///storage/movie.mp4",
            "magnet:?xt=urn:btih:123456",
            "123456789012",
        )
        for (url in urls) {
            assertTrue(url, CloudShareLinks.resolve(video(line("Quark", url)).apply { id = url }, url).isEmpty())
        }
    }

    private fun packed(id: String): String = "$fileId++file-token++$id++share-token"

    private fun line(flagValue: String, vararg urls: String): Movie.Video.UrlBean.UrlInfo =
        Movie.Video.UrlBean.UrlInfo().apply {
            flag = flagValue
            beanList = urls.map { Movie.Video.UrlBean.UrlInfo.InfoBean("Episode", it) }.toMutableList()
        }

    private fun video(vararg lines: Movie.Video.UrlBean.UrlInfo): Movie.Video = Movie.Video().apply {
        urlBean = Movie.Video.UrlBean().apply { infoList = lines.toMutableList() }
    }
}
