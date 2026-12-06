package com.quarkbox.app.data

import kotlin.math.roundToInt

data class GroupingResult(
    val items: List<MediaItem>,
    val filteredNoiseCount: Int = 0
)

/**
 * Smart Media Intent & Classification Engine (MediaParser v3):
 *  1. Filters non-cinema noise: Blu-ray BDMV/VIDEO_TS menu & extra fragments (keeps only main feature),
 *     trailers/extras/samples/ads, and personal/course/screen-recording/WeChat clips.
 *  2. Skips composite technical/edition subfolders (`内嵌简英双语字幕 4K修复`, `全弹幕版 1080P`, `外挂简英双语字幕 1020P`)
 *     and scan root folders (`quarkbox`) so they NEVER become bogus show titles.
 *  3. Detects Quark anti-censorship obfuscation (sandwiched uppercase masks like `大BB朝1566` / `是II相` / `是A首A`,
 *     hyphen masks like `升-华-危机--爆-发-叶`, and single-char CJK spacing like `澳 德 塞`), collapsing spaced CJK
 *     while preventing obfuscated folders from overwriting clean filenames (`The.Odyssey.2026...`).
 *  4. Walks innermost -> outermost for release years (stopping at `+` / `合集` collection wrappers) so
 *     `钢之炼金术师（2003）` / `香巴拉的征服者（2005）` are never shadowed by an outer `(2009)` wrapper.
 *  5. Deduplicates multi-edition TV copies of the same (season, episode), picking the cleanest highest-resolution
 *     version (preferring non-danmaku & 4K > 2K > 1080P > 720P) so episode grids & auto-next stay clean.
 */
object MediaParser {

    private val videoExts = setOf(
        "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "m4v", "ts", "m2ts", "rmvb", "mpg", "mpeg", "vob"
    )
    private val subExts = setOf("ass", "ssa", "srt", "vtt")
    private val resolutionNums = setOf(480, 720, 1020, 1080, 2160)

    private val extraNoiseRegex = Regex(
        """(\b(sample|trailer|teaser|featurette|behind[._\-\s]*the[._\-\s]*scenes?|deleted[._\-\s]*scenes?|making[._\-\s]*of|bonus|extras?|promo|interview|ncop|nced|creditless)\b|预告片?|先导片?|花絮|彩蛋|幕后|制作特辑|访谈|宣传片|片花|试看|样片|菜单|片头|片尾|广告|防走失|加群|公众号|关注|扫码|免责声明)""",
        RegexOption.IGNORE_CASE
    )
    private val shortOpEdRegex = Regex(
        """(^|[\s._\-\[\(])(pv|cm|sp|op|ed)\d{0,2}($|[\s._\-\]\)])""",
        RegexOption.IGNORE_CASE
    )
    private val personalNoiseFileRegex = Regex(
        """^(VID|IMG|MOV|PXL|DCIM|WX|MMexport|wx_camera|ScreenRecord|Screenshot|RPReplay|Record|Camera|douyin|kuaishou|bili|lv_0)[_\-\s]?\d+""",
        RegexOption.IGNORE_CASE
    )
    private val personalNoisePathRegex = Regex(
        """(微信视频|手机备份|相册备份|相机胶卷|录屏|屏幕录制|行车记录|监控录像|直播回放|抖音|快手|小红书|教程|网课|培训|讲座|公开课|考研|考公|真题|课件|作业|会议录像|演示视频|素材库|剪辑素材|模板|短视频)""",
        RegexOption.IGNORE_CASE
    )
    private val courseEpisodeRegex = Regex("""第\s*\d{1,3}\s*[讲节课章]""")

    private val genericDirRegex = Regex(
        """^(来自[：:]分享|我的网盘|全部文件|夸克全部文件|115\s*全部文件|115\s*根目录|夸克根目录|网盘根目录|我的资源|影视库|影视资源|电影合集|剧集合集|电视剧合集|动漫合集|综艺合集|纪录片合集|电影|电视剧|剧集|连续剧|美剧|韩剧|日剧|英剧|国剧|国产剧|港剧|台剧|动漫|动画|番剧|国漫|日漫|纪录片|综艺|合集|全集|系列|全系列|正片|视频|影视|资源|收藏|下载|未分类|新建文件夹|高分电影|蓝光|原盘|国语|粤语|英语|双语|中字|外挂字幕|内嵌字幕|内封字幕|字幕|未删减|修复版|高码率|剧场版|真人版|quarkbox|media|movies?|tv\s*shows?|series|anime|videos?|downloads?|bdmv|stream|video_ts|extras?|bonus|specials?|sp|4k|2k|1080p|1020p|720p|hdr|sdr|uhd)$""",
        RegexOption.IGNORE_CASE
    )
    private val genericFileStemRegex = Regex(
        """^(movie|video|film|main|feature|clip|media|play|stream|full|hd|uhd|bd|raw|正片|全集|主视频|视频|电影|完整版|未删减|高码率|蓝光|原盘|国语|粤语|英语|双语|中字)$""",
        RegexOption.IGNORE_CASE
    )
    private val movieCollectionDirRegex = Regex(
        """(电影|影史|豆瓣|top\s*\d+|排行榜|佳片|经典|片单|合集|全系列|系列|导演作品)""",
        RegexOption.IGNORE_CASE
    )
    private val seasonDirRegex = Regex(
        """^(?:[Ss](?:eason)?\s*0?(\d{1,2})|第\s*(\d{1,2}|[一二三四五六七八九十]+)\s*季)$""",
        RegexOption.IGNORE_CASE
    )
    private val sequelPartRegex = Regex("""第\s*(\d{1,2}|[一二三四五六七八九十]+)\s*部""")
    private val collectionBundleRegex = Regex(
        """(全系列|合集|全\d+-\d+部|全\d+部|\+[^+]+\+)""",
        RegexOption.IGNORE_CASE
    )

    private val sandwichedMaskRegex = Regex(
        """[\u4e00-\u9fa5](?!(?:AI|VR|AR|DNA|UFO|NBA|BBC|NHK|HBO|VIP|CEO|APP|CPU|GPU|USB|KTV|ATM|SOS|DIY|PK)(?:$|[^\u4e00-\u9fa5A-Z]))[A-Z]{1,3}[\u4e00-\u9fa5]"""
    )
    private val leadingIndexMaskRegex = Regex("""^[A-Za-z]\s+[\u4e00-\u9fa5]{1,8}[A-Z](?:$|[\s(（])""")
    private val hyphenObfuscatedRegex = Regex("""[\u4e00-\u9fa5]-[\u4e00-\u9fa5]-[\u4e00-\u9fa5]|--""")
    private val spacedCjkRegex = Regex("""(?:^|[\s/])[\u4e00-\u9fa5](?:\s+[\u4e00-\u9fa5]){2,}(?:$|[\s/])""")
    private val twoCharSpacedCjkRegex = Regex("""^[\u4e00-\u9fa5]\s+[\u4e00-\u9fa5]$""")
    private val cjkAntiCensorSepRegex = Regex("""(?<=[\u4e00-\u9fa5])\s*[丨丶丿乀乁乚乛亅\|｜¦‖╱╲★☆※➕✚✖✕]\s*(?=[\u4e00-\u9fa5])""")

    private val editionTokenRegex = Regex(
        """((?:全|无)?弹幕版?|(?:内嵌|内封|外挂|软|硬|特效|人工|官方|原版|双语|简英|繁英|中英|中日|简中|繁中|简体|繁体|多国|纯英|国英|国粤|国语|粤语|英语|中文){1,5}(?:字幕|中字|双字|音轨|配音|简中|繁中)?|(?:4K|2K|AI|深度|高清)?修复版?|(?:蓝光|原盘|高清|纯净|无水印|限定|加长|未删减|重制|重映|珍藏|收藏|导演剪辑|真人)版?|字幕不遮挡原视频|高码率|已更新|全\d+-\d+部(?:合集)?|全\d+集|共\d+集|\d+-\d+季|\d+\s*部|合集|全系列|剧场版|\d+(?:\.\d+)?\s*(?:GB|MB|G)\b|\b(?:3840x2160|1920x1080|1280x720|2160p|1440p|1080[pi]|1020p|720p|480p|4k|2k|uhd|hdr10?\+?|sdr|dovi|dv|blu-?ray|bdrip|bdremux|web-?dl|webrip|remux|extended|directors?\.?cut|uncut|unrated|x\.?265|x\.?264|h\.?265|h\.?264|hevc|avc|10bit|8bit|atmos|truehd|flac|aac\d*(?:\.\d+)?|dts(?:-?hd)?|ddp\d*(?:\.\d+)?|ac3|2audio|v\d+(?:\.\d+)?)\b)""",
        RegexOption.IGNORE_CASE
    )

    private val animePathHintRegex = Regex("""(动漫|动画|番剧|国漫|日漫|anime|ova|oad)""", RegexOption.IGNORE_CASE)
    private val docPathHintRegex = Regex("""(纪录片|记录片|documentary|bbc|国家地理|探索频道|discovery|nhk)""", RegexOption.IGNORE_CASE)
    private val varietyPathHintRegex = Regex("""(综艺|真人秀|脱口秀|晚会|演唱会|concert|variety)""", RegexOption.IGNORE_CASE)
    private val tvPathHintRegex = Regex("""(电视剧|剧集|美剧|韩剧|日剧|英剧|国剧|国产剧|港剧|台剧|全\s*\d+\s*集|共\s*\d+\s*集|\d+-\d+季)""", RegexOption.IGNORE_CASE)

    fun extOf(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun baseNameOf(name: String): String {
        val idx = name.lastIndexOf('.')
        return if (idx > 0) name.substring(0, idx) else name
    }

    fun isVideo(name: String): Boolean = extOf(name) in videoExts

    fun isSubtitle(name: String): Boolean = extOf(name) in subExts

    fun isObfuscatedText(raw: String): Boolean {
        val s = raw.trim()
        if (s.isEmpty()) return false
        return sandwichedMaskRegex.containsMatchIn(s) ||
            leadingIndexMaskRegex.containsMatchIn(s) ||
            hyphenObfuscatedRegex.containsMatchIn(s) ||
            spacedCjkRegex.containsMatchIn(s) ||
            cjkAntiCensorSepRegex.containsMatchIn(s)
    }

    fun stripCjkAntiCensorSeparators(s: String): String {
        if (s.isEmpty()) return ""
        var cur = s
        repeat(6) {
            val next = cjkAntiCensorSepRegex.replace(cur, "")
            if (next == cur) return cur
            cur = next
        }
        return cur
    }

    fun collapseSpacedCjk(s: String): String {
        if (s.isEmpty()) return ""
        val t = stripCjkAntiCensorSeparators(s)
        if (spacedCjkRegex.containsMatchIn(t) || twoCharSpacedCjkRegex.matches(t.trim())) {
            return Regex("""(?<=[\u4e00-\u9fa5])\s+(?=[\u4e00-\u9fa5])""").replace(t, "")
        }
        return t
    }

    private fun extractTitleFromBrackets(raw: String): String {
        if (raw.isEmpty()) return ""
        val matches = Regex("""[\[【「『《]([^\]】」』》]+)[\]】」』》]""").findAll(raw)
        var fallbackEn = ""
        for (m in matches) {
            val v = m.groupValues[1].trim()
            if (v.length < 2) continue
            if (v.all { it.isDigit() }) continue
            if (seasonDirRegex.matches(v) || genericDirRegex.matches(v)) continue
            var stripped = editionTokenRegex.replace(v, " ")
            stripped = Regex("""[\s\p{P}\p{S}\d]+""").replace(stripped, "")
            if (stripped.length < 2 || genericDirRegex.matches(stripped)) continue
            if (Regex("""^(?:压制|字幕组|官译|国英|国粤|中英|双语|简英|繁英|内嵌|内封|外挂|特效|弹幕|高码|修复|未删减|蓝光|原盘|杜比|无水印)""", RegexOption.IGNORE_CASE).containsMatchIn(v)) {
                continue
            }
            if (hasCjk(v)) return v
            if (fallbackEn.isEmpty()) fallbackEn = v
        }
        return fallbackEn
    }

    fun isTechnicalOrEditionOnly(folderName: String): Boolean {
        val s = folderName.trim()
        if (s.isEmpty()) return true
        if (genericDirRegex.matches(s) || seasonDirRegex.matches(s)) return true
        if (Regex("""^(?:[Ee][Pp]?0*\d{1,4}|[Ss]0*\d{1,2}[Ee][Pp]?0*\d{1,4}|0*\d{1,3}\s*[集话話])$""").matches(s)) return true
        var stripped = Regex("""\[[^\]]*]|【[^】]*】|\([^)]*\)|（[^）]*）""").replace(s, " ")
        stripped = editionTokenRegex.replace(stripped, " ")
        val keepDigits = Regex("""[\s\p{P}\p{S}]+""").replace(stripped, "")
        if (Regex("""^(?:19|20)\d{2}$""").matches(keepDigits) &&
            (Regex("""[\(（]\s*(?:19|20)\d{2}\s*[\)）]""").containsMatchIn(s) ||
                Regex("""(?<!\d)(?:19|20)\d{2}(?!\d)""").findAll(s).count() >= 2)
        ) return false
        stripped = Regex("""[\s\p{P}\p{S}\d]+""").replace(stripped, "")
        if (stripped.length >= 2 && !genericDirRegex.matches(stripped)) return false
        return extractTitleFromBrackets(s).length < 2
    }

    fun parseQuality(name: String, parentFolder: String = ""): MediaQuality {
        val q = parseQualitySingle(name)
        if (q.resolution.isEmpty() && parentFolder.isNotBlank() && !parentFolder.contains("+")) {
            val pq = parseQualitySingle(parentFolder)
            val res = q.resolution.ifBlank { pq.resolution }
            val src = q.source.ifBlank { pq.source }
            val hdr = q.hdr || pq.hdr
            val label = listOfNotNull(
                res.ifBlank { null },
                src.ifBlank { null },
                if (hdr) "HDR" else null
            ).joinToString(" ")
            return q.copy(resolution = res, source = src, hdr = hdr, label = label)
        }
        return q
    }

    private fun parseQualitySingle(name: String): MediaQuality {
        val res = when {
            Regex("""(3840x2160|2160p|4k|uhd)""", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "4K"
            Regex("""(2560x1440|1440p|2k)""", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "2K"
            Regex("""(1920x1080|1080[pi])""", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "1080P"
            Regex("""(1280x720|720p)""", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "720P"
            else -> ""
        }
        val source = when {
            Regex("""remux""", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "REMUX"
            Regex("""(blu-?ray|bdrip|bdremux|\bbd\b)""", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "BluRay"
            Regex("""(web-?dl|webrip)""", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "WEB-DL"
            else -> ""
        }
        val hdr = Regex("""(hdr|dovi|dolby\.?vision|\bdv\b)""", RegexOption.IGNORE_CASE).containsMatchIn(name)
        val codec = when {
            Regex("""(hevc|x\.?265|h\.?265)""", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "H.265"
            Regex("""(avc|x\.?264|h\.?264)""", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "H.264"
            else -> ""
        }
        val label = listOfNotNull(
            res.ifBlank { null },
            source.ifBlank { null },
            if (hdr) "HDR" else null
        ).joinToString(" ")
        return MediaQuality(resolution = res, source = source, hdr = hdr, codec = codec, label = label)
    }

    fun groupMedia(
        videos: List<QuarkFileEntry>,
        subs: List<QuarkFileEntry>,
        rootName: String,
        smartIntentFilter: Boolean = true
    ): GroupingResult {
        var filteredNoise = 0

        // Step 1: Collapse Blu-ray BDMV / DVD VIDEO_TS fragments -> keep ONLY the largest main feature stream per disc
        val discCollapsed = ArrayList<QuarkFileEntry>(videos.size)
        val discBuckets = LinkedHashMap<String, MutableList<QuarkFileEntry>>()
        for (vf in videos) {
            val lowerPath = vf.path.lowercase()
            val bdmvIdx = lowerPath.indexOf("/bdmv/")
            val vtsIdx = lowerPath.indexOf("/video_ts/")
            if (bdmvIdx >= 0 || vtsIdx >= 0) {
                val discRoot = if (bdmvIdx >= 0) lowerPath.substring(0, bdmvIdx) else lowerPath.substring(0, vtsIdx)
                discBuckets.getOrPut(discRoot) { ArrayList() }.add(vf)
            } else {
                discCollapsed.add(vf)
            }
        }
        for ((_, bucket) in discBuckets) {
            val main = bucket.maxByOrNull { it.size }
            if (main != null && (main.size == 0L || main.size >= 150L * 1024L * 1024L)) {
                discCollapsed.add(main)
                filteredNoise += (bucket.size - 1)
            } else {
                filteredNoise += bucket.size
            }
        }

        // Step 2: Filter obvious non-cinema noise (extras/trailers/samples/personal clips/courses)
        val cleanVideos = ArrayList<QuarkFileEntry>(discCollapsed.size)
        for (vf in discCollapsed) {
            if (vf.size in 1 until (5L * 1024L * 1024L)) {
                filteredNoise++
                continue
            }
            if (smartIntentFilter && isNonCinemaNoise(vf)) {
                filteredNoise++
                continue
            }
            cleanVideos.add(vf)
        }

        // Step 3: Sibling Directory Cluster Intent Analysis (detect messy bare-numbered TV folders!)
        val byDir = cleanVideos.groupBy { parentDir(it.path).lowercase() }
        val tvClusterDirs = HashMap<String, Map<String, Int>>()

        for ((dirLower, dirFiles) in byDir) {
            if (dirFiles.size < 2) continue
            val rawDir = parentDir(dirFiles.first().path)
            val inferred = inferDirectoryEpisodeCluster(dirFiles, rawDir)
            if (inferred != null) {
                tvClusterDirs[dirLower] = inferred
            }
        }

        // Step 4: Drop standalone tiny clips (< 25MB) that are NOT part of a TV/anime cluster
        val eligibleVideos = ArrayList<QuarkFileEntry>(cleanVideos.size)
        for (vf in cleanVideos) {
            val inTvCluster = tvClusterDirs.containsKey(parentDir(vf.path).lowercase())
            val hasExplicitEp = parseExplicitSeasonEpisode(baseNameOf(vf.name), vf.path) != null
            if (smartIntentFilter && !inTvCluster && !hasExplicitEp && vf.size in 1 until (25L * 1024L * 1024L)) {
                filteredNoise++
                continue
            }
            eligibleVideos.add(vf)
        }

        // Step 5: Smart multi-signal title extraction + grouping
        val groups = LinkedHashMap<String, MutableGroup>()
        val now = System.currentTimeMillis()

        for (vf in eligibleVideos) {
            val baseName = baseNameOf(vf.name)
            val ext = extOf(vf.name)
            val dir = parentDir(vf.path)
            val dirLower = dir.lowercase()
            val parentFolderName = dir.substringAfterLast('/')
            val dirCluster = tvClusterDirs[dirLower]

            val explicitSe = parseExplicitSeasonEpisode(baseName, vf.path)
            val clusterEp = dirCluster?.get(vf.fid)
            val singleLooseEp = if (explicitSe == null && clusterEp == null) {
                val loose = parseLooseEpisodeNumber(baseName)
                val pathSeason = extractSeasonFromPath(vf.path)
                if (loose != null && loose.second.isEmpty() && (pathSeason != null || tvPathHintRegex.containsMatchIn(vf.path))) {
                    (pathSeason ?: 1) to loose.first
                } else null
            } else null
            val isTv = explicitSe != null || clusterEp != null || singleLooseEp != null
            val season = explicitSe?.first ?: singleLooseEp?.first ?: if (isTv) (extractSeasonFromPath(vf.path) ?: 1) else null
            val episode = explicitSe?.second ?: clusterEp ?: singleLooseEp?.second

            val year = parseBestYear(baseName, vf.path)
            val extracted = extractBestTitleAndAlias(baseName, vf.path, isTv, rootName)
            val title = extracted.primary.ifBlank { baseName }
            val altTitle = extracted.englishAlias

            val kind = if (isTv) "tv" else "movie"
            val category = inferCategory(vf.path, isTv)
            val normTitle = normalizeKey(title)
            val key = "$kind:$normTitle:${if (isTv) "" else (year?.toString() ?: "")}"

            val grp = groups.getOrPut(key) {
                MutableGroup(
                    id = (if (isTv) "t_" else "m_") + AppStore.sha1Short(key, 14),
                    key = key,
                    provider = vf.provider.ifBlank { "quark" },
                    kind = kind,
                    category = category,
                    title = title,
                    rawTitle = title,
                    altTitle = altTitle,
                    year = year,
                    season = season,
                    addedAt = if (vf.updatedAt > 0L) vf.updatedAt else now,
                    updatedAt = now,
                    sourceRootName = rootName,
                    sourcePath = vf.path
                )
            }
            if (grp.altTitle.isBlank() && altTitle.isNotBlank()) grp.altTitle = altTitle
            if (year != null && (grp.year == null || (isTv && year < grp.year!!))) grp.year = year

            grp.files.add(
                MediaFile(
                    fid = vf.fid,
                    name = vf.name,
                    path = vf.path,
                    size = vf.size,
                    season = season,
                    episode = episode,
                    quality = parseQuality(vf.name, parentFolderName),
                    ext = ext,
                    updatedAt = vf.updatedAt,
                    provider = vf.provider.ifBlank { "quark" },
                    pickCode = vf.pickCode
                )
            )
        }

        val items = groups.values.map { g ->
            val sortedFiles = if (g.kind == "tv") {
                deduplicateTvEpisodes(g.files).sortedWith(
                    compareBy<MediaFile>({ it.season ?: 1 }, { it.episode ?: 0 }, { it.name.lowercase() })
                )
            } else {
                g.files.sortedByDescending { it.size }
            }
            MediaItem(
                id = g.id,
                key = g.key,
                provider = g.provider,
                kind = g.kind,
                category = g.category,
                title = g.title,
                rawTitle = g.rawTitle,
                altTitle = g.altTitle,
                year = g.year,
                season = g.season,
                addedAt = g.addedAt,
                updatedAt = g.updatedAt,
                sourceRootName = g.sourceRootName,
                sourcePath = g.sourcePath,
                defaultFid = sortedFiles.firstOrNull()?.fid.orEmpty(),
                files = sortedFiles
            )
        }

        return GroupingResult(
            items = attachSubtitlesByPath(items, subs),
            filteredNoiseCount = filteredNoise
        )
    }

    fun deduplicateTvEpisodes(files: List<MediaFile>): List<MediaFile> {
        if (files.size <= 1) return files
        val bestByKey = LinkedHashMap<String, MediaFile>()
        val noSe = ArrayList<MediaFile>()
        for (f in files) {
            val ep = f.episode
            if (ep == null) {
                noSe.add(f)
                continue
            }
            val prov = f.provider.ifBlank { "quark" }.lowercase()
            val k = "$prov:${f.season ?: 1}:$ep"
            val cur = bestByKey[k]
            if (cur == null || scoreTvEditionFile(f) > scoreTvEditionFile(cur)) {
                bestByKey[k] = f
            }
        }
        return bestByKey.values.toList() + noSe
    }

    fun collapseBestEpisodeAcrossProviders(files: List<MediaFile>): List<MediaFile> {
        if (files.size <= 1) return files
        val bestBySe = LinkedHashMap<String, MediaFile>()
        val noSe = ArrayList<MediaFile>()
        for (f in files) {
            val ep = f.episode
            if (ep == null) {
                noSe.add(f)
                continue
            }
            val k = "${f.season ?: 1}:$ep"
            val cur = bestBySe[k]
            if (cur == null || scoreTvEditionFile(f) > scoreTvEditionFile(cur)) {
                bestBySe[k] = f
            }
        }
        return (bestBySe.values.toList() + noSe).sortedWith(
            compareBy<MediaFile>({ it.season ?: 1 }, { it.episode ?: 0 }, { it.name.lowercase() })
        )
    }

    fun scoreTvEditionFile(f: MediaFile): Int {
        var sc = when (f.quality.resolution) {
            "4K" -> 45
            "2K" -> 32
            "1080P" -> 22
            "720P" -> 10
            else -> 0
        }
        sc += when (f.quality.source) {
            "REMUX" -> 12
            "BluRay" -> 8
            "WEB-DL" -> 5
            else -> 0
        }
        if (!f.path.contains("弹幕")) sc += 18
        if (f.quality.hdr) sc += 4
        sc += minOf(12L, f.size / (250L * 1024L * 1024L)).toInt()
        return sc
    }

    private fun isNonCinemaNoise(vf: QuarkFileEntry): Boolean {
        val base = baseNameOf(vf.name)
        val parent = parentDir(vf.path).substringAfterLast('/')
        val fullPath = vf.path

        if (personalNoiseFileRegex.containsMatchIn(base)) return true
        if (personalNoisePathRegex.containsMatchIn(fullPath)) return true
        if (courseEpisodeRegex.containsMatchIn(base) && !tvPathHintRegex.containsMatchIn(fullPath)) return true
        if (extraNoiseRegex.containsMatchIn(base) || extraNoiseRegex.containsMatchIn(parent)) {
            if (vf.size == 0L || vf.size < 900L * 1024L * 1024L) return true
        }
        if (shortOpEdRegex.containsMatchIn(base) && (vf.size == 0L || vf.size < 450L * 1024L * 1024L)) return true
        return false
    }

    private fun inferDirectoryEpisodeCluster(dirFiles: List<QuarkFileEntry>, dirPath: String): Map<String, Int>? {
        if (dirFiles.any { sequelPartRegex.containsMatchIn(it.name) }) return null
        val distinctYears = dirFiles.mapNotNull { parseYearFromSingle(baseNameOf(it.name)) }.distinct()
        if (distinctYears.size >= 2) return null

        val extracted = HashMap<String, Int>()
        val stemPrefixes = ArrayList<String>()
        var explicitCount = 0

        for (vf in dirFiles) {
            val base = baseNameOf(vf.name)
            val explicit = parseExplicitSeasonEpisode(base, vf.path)
            if (explicit != null) {
                explicitCount++
                extracted[vf.fid] = explicit.second
                continue
            }
            val loose = parseLooseEpisodeNumber(base)
            if (loose != null) {
                extracted[vf.fid] = loose.first
                stemPrefixes.add(normalizeKey(loose.second))
            }
        }

        if (explicitCount >= 2 && extracted.size >= (dirFiles.size * 0.6)) {
            return extracted
        }

        if (extracted.size >= 2 && extracted.size >= (dirFiles.size * 0.7)) {
            val epNums = extracted.values.toSet()
            if (epNums.size < 2) return null
            val minEp = epNums.minOrNull() ?: return null
            val maxEp = epNums.maxOrNull() ?: return null
            if (minEp !in 0..500 || maxEp > 1500) return null

            val nonEmpty = stemPrefixes.filter { it.isNotEmpty() }
            if (nonEmpty.isEmpty()) return extracted
            val dominantCount = nonEmpty.groupingBy { it }.eachCount().values.maxOrNull() ?: 0
            if (dominantCount >= (nonEmpty.size * 0.65)) return extracted

            // Support per-episode subtitle filenames (`01 漫长的秋天.mkv`, `02 响亮的名字.mkv`, ...) inside a specific show/season folder
            val parentLeaf = dirPath.substringAfterLast('/')
            val hasSeasonOrTvHint = extractSeasonFromPath(dirPath) != null || tvPathHintRegex.containsMatchIn(dirPath)
            val isSpecificShowDir = parentLeaf.isNotBlank() &&
                !isTechnicalOrEditionOnly(parentLeaf) &&
                !collectionBundleRegex.containsMatchIn(parentLeaf) &&
                !movieCollectionDirRegex.containsMatchIn(parentLeaf)
            val isContiguousSeq = epNums.size >= 3 && minEp <= 2 && maxEp <= epNums.size + 4
            if ((hasSeasonOrTvHint && minEp <= 5) || (isSpecificShowDir && isContiguousSeq)) {
                return extracted
            }
        }
        return null
    }

    private fun parseLooseEpisodeNumber(baseName: String): Pair<Int, String>? {
        val cleanedTags = Regex("""[\[【\(（][^\]】\)）]*(?:4k|2k|1080[pi]|720p|hdr|sdr|hevc|x265|x264|中字|双语|国语|粤语|字幕|修复|未删减|高码|蓝光|原盘|WEB)[^\]】\)）]*[\]】\)）]""", RegexOption.IGNORE_CASE)
            .replace(baseName, " ")
        val stripped = stripTechnicalTags(cleanedTags).trim(' ', '-', '_', '.', '·')
        if (stripped.isEmpty()) return null
        Regex("""^0*(\d{1,3})$""").matchEntire(stripped)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: return null
            if (n in 1..999 && n !in resolutionNums) return n to ""
        }
        Regex("""^(.*?)[\s._\-\(\[【（]+0*(\d{1,3})[\)\]】）]?$""").matchEntire(stripped)?.let { m ->
            val prefix = m.groupValues[1].trim()
            val n = m.groupValues[2].toIntOrNull() ?: return null
            if (n in 1..999 && n !in resolutionNums && !prefix.endsWith("第")) {
                return n to prefix
            }
        }
        Regex("""^0*(\d{1,3})[\s._\-]+(.+)$""").matchEntire(stripped)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: return null
            val rest = m.groupValues[2].trim()
            if (n in 1..999 && n !in resolutionNums) return n to rest
        }
        return null
    }

    private data class TitleExtraction(val primary: String, val englishAlias: String)

    private fun extractBestTitleAndAlias(
        baseName: String,
        fullPath: String,
        isTv: Boolean,
        rootName: String
    ): TitleExtraction {
        val fileCand = cleanTitleCandidate(baseName)
        val segments = fullPath.split('/').filter { it.isNotBlank() }.dropLast(1)
        val normRoot = normalizeKey(rootName)

        var folderCand = ""
        var folderRaw = ""
        var folderScore = -999
        var rootFallbackCand = ""
        var rootFallbackRaw = ""
        for (i in segments.lastIndex downTo maxOf(0, segments.lastIndex - 4)) {
            val seg = segments[i].trim()
            if (isTechnicalOrEditionOnly(seg)) continue

            val cleaned = cleanFolderCandidate(seg, isTv)
            val cleanedIsYearTitle = cleaned.length == 4 && cleaned.all { it.isDigit() } && (cleaned.startsWith("19") || cleaned.startsWith("20"))
            if (cleaned.length < 2 || (!cleanedIsYearTitle && isTechnicalOrEditionOnly(cleaned))) continue

            if (i == 0 && segments.size >= 2 && normRoot.isNotEmpty() && normalizeKey(seg) == normRoot) {
                rootFallbackCand = cleaned
                rootFallbackRaw = seg
                continue
            }

            val depthFromFile = segments.lastIndex - i
            val sc = scoreTitleCandidate(cleaned, seg) - depthFromFile * 4
            if (sc > folderScore) {
                folderScore = sc
                folderCand = cleaned
                folderRaw = seg
            }
        }
        if (folderCand.isBlank() && rootFallbackCand.isNotBlank()) {
            folderCand = rootFallbackCand
            folderRaw = rootFallbackRaw
            folderScore = scoreTitleCandidate(folderCand, folderRaw)
        }

        val fileCleanScore = scoreTitleCandidate(fileCand, baseName)
        val allDigits = fileCand.isNotEmpty() && fileCand.all { it.isDigit() }
        val isYearTitle = allDigits && fileCand.length == 4 && (fileCand.startsWith("19") || fileCand.startsWith("20"))
        val isGenericOrEmptyFile = fileCand.length < 2 ||
            (allDigits && !isYearTitle) ||
            genericFileStemRegex.matches(fileCand) ||
            isTechnicalOrEditionOnly(fileCand)
        val isBareEpPrefixedTvFile = isTv && Regex("""^0*\d{1,3}(?:[\s._\-]+|$)""").containsMatchIn(baseName.trim())

        val chosenRaw = when {
            isGenericOrEmptyFile || (isBareEpPrefixedTvFile && folderCand.isNotBlank()) -> folderCand.ifBlank { fileCand }
            isTv && folderCand.isNotBlank() && folderScore >= fileCleanScore + 15 -> folderCand
            folderCand.isNotBlank() && fileCleanScore < 10 && folderScore > fileCleanScore -> folderCand
            else -> fileCand
        }

        val split = splitBilingualTitle(chosenRaw)
        var primary = split.primary
        var enAlias = split.englishAlias

        if (!hasCjk(primary) && hasCjk(folderCand) && !isObfuscatedText(folderRaw) && !collectionBundleRegex.containsMatchIn(folderRaw)) {
            val folderCjk = splitBilingualTitle(folderCand).primary
            if (folderCjk.length >= 2) {
                if (enAlias.isBlank() && !genericFileStemRegex.matches(primary)) enAlias = primary
                if ((!isTv && !sequelPartRegex.containsMatchIn(folderCjk)) || isTv) {
                    primary = folderCjk
                }
            }
        }

        return TitleExtraction(primary = primary.ifBlank { chosenRaw }, englishAlias = enAlias)
    }

    private fun scoreTitleCandidate(cleaned: String, raw: String): Int {
        if (cleaned.length < 2) return -100
        val allDigits = cleaned.all { it.isDigit() }
        val isYearTitle = allDigits && cleaned.length == 4 && (cleaned.startsWith("19") || cleaned.startsWith("20"))
        if (allDigits && !isYearTitle) return -90
        if (!isYearTitle && (genericFileStemRegex.matches(cleaned) || isTechnicalOrEditionOnly(cleaned))) return -85
        var sc = 20
        if (isObfuscatedText(raw)) sc -= 60
        if (collectionBundleRegex.containsMatchIn(raw)) sc -= 55
        if (hasCjk(cleaned)) sc += 25
        if (cleaned.length in 2..28) sc += 10
        if (cleaned.length > 40) sc -= 15
        return sc
    }

    private fun splitBilingualTitle(title: String): TitleExtraction {
        val trimmed = title.trim()
        Regex("""^([\u4e00-\u9fa5][\u4e00-\u9fa5\d：:·\-\s]{0,30})\s+([A-Za-z][A-Za-z0-9\s:'\-]{2,})$""").matchEntire(trimmed)?.let { m ->
            val cn = m.groupValues[1].trim()
            val en = m.groupValues[2].trim()
            if (cn.length >= 2) return TitleExtraction(cn, en)
        }
        Regex("""^([A-Za-z][A-Za-z0-9\s:'\-]{2,})\s+([\u4e00-\u9fa5][\u4e00-\u9fa5\d：:·\-\s]{1,30})$""").matchEntire(trimmed)?.let { m ->
            val en = m.groupValues[1].trim()
            val cn = m.groupValues[2].trim()
            if (cn.length >= 2) return TitleExtraction(cn, en)
        }
        return TitleExtraction(trimmed, if (!hasCjk(trimmed)) trimmed else "")
    }

    private fun inferCategory(fullPath: String, isTv: Boolean): String = when {
        docPathHintRegex.containsMatchIn(fullPath) -> "documentary"
        varietyPathHintRegex.containsMatchIn(fullPath) -> "variety"
        animePathHintRegex.containsMatchIn(fullPath) -> "anime"
        isTv -> "tv"
        else -> "movie"
    }

    private class MutableGroup(
        val id: String,
        val key: String,
        val provider: String,
        val kind: String,
        val category: String,
        val title: String,
        val rawTitle: String,
        var altTitle: String,
        var year: Int?,
        val season: Int?,
        val addedAt: Long,
        val updatedAt: Long,
        val sourceRootName: String,
        val sourcePath: String,
        val files: MutableList<MediaFile> = ArrayList()
    )

    private fun parseExplicitSeasonEpisode(name: String, fullPath: String): Pair<Int, Int>? {
        Regex("""[Ss](\d{1,2})\s*[Ee][Pp]?(\d{1,4})""").find(name)?.let { m ->
            val s = m.groupValues[1].toIntOrNull() ?: 1
            val e = m.groupValues[2].toIntOrNull() ?: 1
            return s to e
        }
        Regex("""第\s*(\d{1,3})\s*[集话話]""").find(name)?.let { m ->
            val e = m.groupValues[1].toIntOrNull() ?: 1
            val s = extractSeasonFromPath(fullPath) ?: 1
            return s to e
        }
        Regex("""(?:^|[\s._\-\[\(【（])0*(\d{1,3})\s*[集话話](?:$|[\s._\-\]\)】）])""").find(name)?.let { m ->
            val e = m.groupValues[1].toIntOrNull() ?: 1
            val s = extractSeasonFromPath(fullPath) ?: 1
            return s to e
        }
        Regex("""(?:^|[\s._\-\[\(【（])[Ee][Pp]?0*(\d{1,3})(?:$|[\s._\-\]\)】）\u4e00-\u9fa5])""").find(name)?.let { m ->
            val e = m.groupValues[1].toIntOrNull() ?: 1
            val s = extractSeasonFromPath(fullPath) ?: 1
            return s to e
        }
        return null
    }

    private fun extractSeasonFromPath(path: String): Int? {
        val segs = path.split('/').filter { it.isNotBlank() }
        for (i in segs.lastIndex downTo 0) {
            val m = Regex("""第\s*(\d{1,2}|[一二三四五六七八九十]+)\s*季|[Ss]eason\s*0?(\d{1,2})|(?:^|[\s._\-\[])[Ss]0?(\d{1,2})(?:$|[\s._\-\]])""")
                .find(segs[i]) ?: continue
            val raw = m.groupValues[1].ifBlank { m.groupValues[2].ifBlank { m.groupValues[3] } }
            val v = raw.toIntOrNull() ?: chineseNumToInt(raw)
            if (v != null) return v
        }
        return null
    }

    private fun chineseNumToInt(s: String): Int? = when (s) {
        "一" -> 1; "二" -> 2; "三" -> 3; "四" -> 4; "五" -> 5
        "六" -> 6; "七" -> 7; "八" -> 8; "九" -> 9; "十" -> 10
        else -> null
    }

    private fun parseBestYear(baseName: String, fullPath: String): Int? {
        parseYearFromSegment(baseName)?.let { return it }
        val segs = fullPath.split('/').filter { it.isNotBlank() }.dropLast(1)
        var sawSpecificChild = false
        for (i in segs.lastIndex downTo 0) {
            val seg = segs[i].trim()
            if (sawSpecificChild && collectionBundleRegex.containsMatchIn(seg)) break
            parseYearFromSegment(seg)?.let { return it }
            if (!isTechnicalOrEditionOnly(seg)) sawSpecificChild = true
        }
        return null
    }

    private fun parseYearFromSegment(s: String): Int? {
        if (s.isBlank()) return null
        Regex("""[\(（]\s*(19[4-9]\d|20[0-3]\d)(?:-\d{1,2})?\s*[\)）]""").find(s)?.let {
            return it.groupValues[1].toIntOrNull()
        }
        return parseYearFromSingle(s)
    }

    private fun parseYearFromSingle(s: String): Int? {
        if (s.isBlank()) return null
        val cleaned = Regex("""(19|20)\d{2}年(?:重新|修复|重制|重映|4k)""", RegexOption.IGNORE_CASE).replace(s, "")
        val matches = Regex("""(?<!\d)(19[4-9]\d|20[0-3]\d)(?!\d)""").findAll(cleaned).toList()
        return matches.lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun stripTechnicalTags(raw: String): String {
        var s = raw
        s = Regex("""\b(3840x2160|1920x1080|1280x720|2160p|1440p|1080[pi]|1020p|720p|480p|4k|2k|uhd|hdr10?\+?|sdr|dovi|dv|blu-?ray|bdrip|bdremux|web-?dl|webrip|remux|extended|directors?\.?cut|uncut|unrated|x\.?265|x\.?264|h\.?265|h\.?264|hevc|avc|10bit|8bit|atmos|truehd|flac|aac\d*(?:\.\d+)?|dts(?:-?hd)?|ddp\d*(?:\.\d+)?|ac3|2audio|v\d+(?:\.\d+)?)\b.*$""", RegexOption.IGNORE_CASE).replace(s, "")
        s = Regex("""((?:全|无)?弹幕版?|(?:内嵌|内封|外挂|软|硬|特效|人工|官方|原版)(?:双语|简英|繁英|中英|中日|简中|繁中|简体|繁体|多国|纯英|国英|国粤)?(?:字幕|中字|双字|简中|繁中)?|限定版|加长版|导演剪辑版|未删减版?|蓝光原盘|修复版|深度修复|4K修复|珍藏版|收藏版|高码率|国英双语|国粤双语|国英多音轨|中英双字|简英双语字幕|英语中字|已更新|全\d+集|共\d+集|全\d+季|共\d+季|全?\d+-\d+季|\d+(?:\.\d+)?G).*$""", RegexOption.IGNORE_CASE).replace(s, "")
        return s
    }

    private fun cleanTitleCandidate(baseName: String): String {
        var s = baseName
        val brackets = Regex("""\[([^\]]+)]""").findAll(s).toList()
        if (brackets.isNotEmpty() && s.startsWith("[")) {
            val cjkBracket = brackets.firstOrNull { bm ->
                val v = bm.groupValues[1].trim()
                hasCjk(v) && !Regex("""(合集|全系列|字幕|音轨|蓝光|原盘|杜比|压制|国英|中字|4K|HDR|修复|高码率)""", RegexOption.IGNORE_CASE).containsMatchIn(v)
            }
            if (cjkBracket != null) {
                val chosen = cjkBracket.groupValues[1].trim()
                val after = s.substring(cjkBracket.range.last + 1)
                val cleanAfter = stripTechnicalTags(
                    Regex("""\[[^\]]*]|【[^】]*】""").replace(after, " ")
                        .replace(Regex("""[Ss]\d{1,2}\s*[Ee][Pp]?\d{1,4}.*$"""), "")
                        .replace(Regex("""(?<!\d)(19[4-9]\d|20[0-3]\d)(?!\d).*$"""), "")
                        .replace(Regex("""[._]+"""), " ")
                ).trim(' ', '-', '_', '.', '：', ':')
                return if (cleanAfter.length >= 4 && !hasCjk(cleanAfter)) "$chosen $cleanAfter" else chosen
            }
        }

        s = Regex("""《([^》]+)》""").replace(s, "$1 ")
        s = Regex("""\[[^\]]*]|【[^】]*】|「[^」]*」|『[^』]*』""").replace(s, " ")
        s = Regex("""[\(（][^\)）]*(3840|1920|2160|1080|1020|720|4k|hdr|sdr|bluray|bdrip|\bbd\b|web|x\.?265|x\.?264|hevc|flac|aac|atmos|truehd|国语|中字|字幕|限定|加长|未删减|已更新|修复|弹幕)[^\)）]*[\)）]""", RegexOption.IGNORE_CASE).replace(s, " ")
        s = Regex("""[\(（]\s*(19[4-9]\d|20[0-3]\d)(?:-\d{1,2})?\s*[\)）].*$""").replace(s, "")
        s = Regex("""[Ss]\d{1,2}\s*[Ee][Pp]?\d{1,4}.*$""").replace(s, "")
        s = Regex("""第\s*\d{1,3}\s*[集话話].*$""").replace(s, "")
        s = Regex("""(?:^|[\s._\-])0*\d{1,3}\s*[集话話](?:$|[\s._\-].*$)""").replace(s, "")
        s = Regex("""(?:^|[\s._\-])[Ee][Pp]?0*\d{1,4}(?:$|[\s._\-\u4e00-\u9fa5].*$)""").replace(s, "")
        s = Regex("""(?<=\S)\s*(?<!\d)(19[4-9]\d|20[0-3]\d)(?!\d).*$""").replace(s, "")
        s = stripTechnicalTags(s)
        s = Regex("""[._]+""").replace(s, " ")
        s = collapseSpacedCjk(s)
        return Regex("""\s{2,}""").replace(s, " ").trim(' ', '-', '_', '.', '：', ':', '(', '（')
    }

    private fun cleanFolderCandidate(folderName: String, isTv: Boolean): String {
        val rawTrim = folderName.trim()
        var s = rawTrim
        s = Regex("""^[A-Za-z]\s+(?=[\u4e00-\u9fa5《\[【])""").replace(s, "")
        s = Regex("""《([^》]+)》""").replace(s, "$1 ")
        s = Regex("""\[[^\]]*]|【[^】]*】|「[^」]*」|『[^』]*』""").replace(s, " ")
        s = Regex("""[\(（]\s*(19[4-9]\d|20[0-3]\d)(?:-\d{1,2})?\s*[\)）].*$""").replace(s, "")
        s = Regex("""[\(（][^\)）]*(已更新|全\d+集|共\d+集|全\d+季|共\d+季|全?\d+-\d+季|4k|1080|1020|hdr|未删减|修复|字幕|弹幕)[^\)）]*[\)）]""", RegexOption.IGNORE_CASE).replace(s, " ")
        s = stripTechnicalTags(s)
        s = Regex("""(?<=\S)\s*(?<!\d)(19[4-9]\d|20[0-3]\d)(?!\d).*$""").replace(s, "").trim()
        if (isTv) {
            s = Regex("""[\s·:：\-]*(?:第\s*(?:\d{1,2}|[一二三四五六七八九十]+)\s*季|Season\s*\d{1,2}|S0?\d{1,2})\s*$""", RegexOption.IGNORE_CASE).replace(s, "")
        }
        s = Regex("""[._]+""").replace(s, " ")
        s = collapseSpacedCjk(s)
        val cleaned = Regex("""\s{2,}""").replace(s, " ").trim(' ', '-', '_', '.', '：', ':', '(', '（')
        if (cleaned.length < 2 || isTechnicalOrEditionOnly(cleaned)) {
            val fromBracket = extractTitleFromBrackets(rawTrim)
            if (fromBracket.length >= 2) {
                var b = stripTechnicalTags(fromBracket)
                b = Regex("""(?<=\S)\s*(?<!\d)(19[4-9]\d|20[0-3]\d)(?!\d).*$""").replace(b, "").trim()
                if (isTv) {
                    b = Regex("""[\s·:：\-]*(?:第\s*(?:\d{1,2}|[一二三四五六七八九十]+)\s*季|Season\s*\d{1,2}|S0?\d{1,2})\s*$""", RegexOption.IGNORE_CASE).replace(b, "")
                }
                b = collapseSpacedCjk(Regex("""[._]+""").replace(b, " "))
                b = Regex("""\s{2,}""").replace(b, " ").trim(' ', '-', '_', '.', '：', ':', '(', '（')
                if (b.length >= 2) return b
            }
        }
        return cleaned
    }

    fun hasCjk(s: String): Boolean = s.any { it in '\u4E00'..'\u9FFF' }

    fun normalizeKey(title: String): String =
        Regex("""[\s\p{P}\p{S}丨丶丿乀乁乚乛亅]+""").replace(stripCjkAntiCensorSeparators(title).lowercase(), "")

    private fun parentDir(path: String): String {
        if (path.isBlank()) return "/"
        val idx = path.lastIndexOf('/')
        return if (idx > 0) path.substring(0, idx) else "/"
    }

    private fun tokens(name: String): List<String> =
        Regex("""[^a-z0-9\u4e00-\u9fa5]+""")
            .split(baseNameOf(name).lowercase())
            .filter { it.length >= 2 }

    private fun matchScore(videoName: String, subName: String): Int {
        val a = tokens(videoName)
        val b = tokens(subName).toHashSet()
        if (a.isEmpty() || b.isEmpty()) return 0
        val hit = a.count { it in b }
        var score = ((100.0 * hit) / a.size).roundToInt()
        if (Regex("""(chs|chi|zh|双语|简中|中文|字幕)""", RegexOption.IGNORE_CASE).containsMatchIn(subName)) {
            score += 15
        }
        return score
    }

    private fun attachSubtitlesByPath(
        items: List<MediaItem>,
        subs: List<QuarkFileEntry>
    ): List<MediaItem> {
        if (subs.isEmpty()) return items
        val byDir = HashMap<String, MutableList<QuarkFileEntry>>()
        for (s in subs) {
            val d = parentDir(s.path).lowercase()
            byDir.getOrPut(d) { ArrayList() }.add(s)
        }

        return items.map { item ->
            val dirs = HashSet<String>()
            for (f in item.files) {
                val d = parentDir(f.path).lowercase()
                dirs.add(d)
                if (d != "/") dirs.add(parentDir(d))
            }
            val cands = ArrayList<Pair<QuarkFileEntry, Int>>()
            val seen = HashSet<String>()
            for (d in dirs) {
                val list = byDir[d] ?: continue
                for (s in list) {
                    if (!seen.add(s.fid)) continue
                    val best = item.files.maxOfOrNull { f -> matchScore(f.name, s.name) } ?: 0
                    cands.add(s to best)
                }
            }
            if (cands.isEmpty()) return@map item
            cands.sortByDescending { it.second }
            val tracks = cands.take(10).mapIndexed { i, (s, _) ->
                SubtitleTrack(
                    fid = s.fid,
                    name = s.name,
                    ext = extOf(s.name).ifBlank { "srt" },
                    isDefault = i == 0,
                    provider = s.provider.ifBlank { "quark" },
                    pickCode = s.pickCode
                )
            }
            item.copy(
                subtitles = tracks,
                defaultSubtitle = tracks.first().fid
            )
        }
    }
}
