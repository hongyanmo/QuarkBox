import Foundation

public final class LibraryScanner {
    private let store: AppStore
    private let quark: QuarkClient
    private let net115: Netdisk115Client
    private let meta: MetadataService

    public init(store: AppStore, quark: QuarkClient, net115: Netdisk115Client, meta: MetadataService) {
        self.store = store
        self.quark = quark
        self.net115 = net115
        self.meta = meta
    }

    public func scanAll(
        onProgress: @escaping @Sendable (ScanProgress) -> Void,
        onLibraryUpdate: @escaping @Sendable ([MediaItem]) -> Void
    ) async throws -> [MediaItem] {
        var progress = ScanProgress(running: true, phase: "正在准备扫描…", detail: "")
        onProgress(progress)

        var roots = store.config.scanRoots
        if roots.isEmpty {
            if quark.hasCookie { roots.append(ScanRoot(fid: "0", name: "夸克全部文件", path: "/", provider: "quark")) }
            if net115.hasAuth { roots.append(ScanRoot(fid: "0", name: "115 全部文件", path: "/", provider: "115")) }
            if roots.isEmpty { roots = [ScanRoot(fid: "0", name: "全部文件", path: "/", provider: "quark")] }
        }

        var oldByKey: [String: MediaItem] = [:]
        var oldLockedByFid: [String: MediaItem] = [:]
        for it in store.library {
            oldByKey[it.key] = it
            if it.manualLocked {
                for f in it.files where !f.fid.isEmpty {
                    oldLockedByFid[f.fid] = it
                }
            }
        }

        var mergedByKey: [String: MediaItem] = [:]
        var totalFilteredNoise = 0

        for root in roots {
            try Task.checkCancellation()
            let prov = root.provider.isEmpty ? "quark" : root.provider
            let provPrefix = prov == "115" ? "[115] " : ""
            progress.phase = "正在扫描\(provPrefix)「\(root.name)」"
            onProgress(progress)

            var videos: [QuarkFileEntry] = []
            var subs: [QuarkFileEntry] = []
            var visited: Set<String> = []
            var queue: [(fid: String, path: String, depth: Int)] = [(root.fid, "/" + root.name, 0)]

            while !queue.isEmpty {
                try Task.checkCancellation()
                let cur = queue.removeFirst()
                if cur.depth > 8 { continue }
                let vKey = "\(prov):\(cur.fid)"
                if visited.contains(vKey) { continue }
                visited.insert(vKey)

                progress.detail = cur.path
                onProgress(progress)

                let entries = prov == "115"
                    ? try await net115.listDir(cid: cur.fid)
                    : try await quark.listDir(fid: cur.fid)
                for var entry in entries {
                    entry.path = cur.path + "/" + entry.name
                    entry.provider = prov
                    if entry.isDir {
                        queue.append((entry.fid, entry.path, cur.depth + 1))
                    } else {
                        progress.scannedFiles += 1
                        if MediaParser.isVideo(entry.name) {
                            videos.append(entry)
                            progress.videosFound += 1
                        } else if MediaParser.isSubtitle(entry.name) {
                            subs.append(entry)
                        }
                    }
                }
                onProgress(progress)
            }

            let grpRes = MediaParser.groupMediaWithIntent(videos: videos, subs: subs, rootName: root.name, smartIntentFilter: true)
            totalFilteredNoise += grpRes.filteredNoiseCount
            for var it in grpRes.items {
                let lockedPrev: MediaItem? = {
                    if let p = oldByKey[it.key], p.manualLocked { return p }
                    for f in it.files {
                        if let p = oldLockedByFid[f.fid] { return p }
                    }
                    return nil
                }()

                if let prev = lockedPrev {
                    it.manualLocked = true
                    if !prev.title.isEmpty { it.title = prev.title }
                    if !prev.kind.isEmpty { it.kind = prev.kind }
                    if !prev.category.isEmpty { it.category = prev.category }
                    if let py = prev.year { it.year = py }
                    it.meta = prev.meta
                    if !prev.cover.isEmpty { it.cover = prev.cover }
                    if !prev.coverRemote.isEmpty { it.coverRemote = prev.coverRemote }
                } else if let prev = oldByKey[it.key], let pm = prev.meta,
                          MetadataService.isMetaConsistentWithLocal(item: it, meta: pm) {
                    it.meta = pm
                    if !prev.cover.isEmpty { it.cover = prev.cover }
                    if !prev.coverRemote.isEmpty { it.coverRemote = prev.coverRemote }
                    let seasons = Set(it.files.compactMap { $0.season })
                    let disp = (it.kind == "tv" && seasons.count >= 2) ? MetadataService.stripSeasonSuffix(pm.title) : pm.title
                    if !disp.isEmpty { it.title = disp }
                    if let my = pm.year { it.year = my }
                }
                mergedByKey[it.key] = it
            }
        }

        var finalList = Array(mergedByKey.values)
        finalList.sort { $0.addedAt > $1.addedAt }
        progress.totalItems = finalList.count

        // Persist & display scanned items immediately before matching posters
        store.library = finalList
        store.config.lastScanAt = JsonHelper.nowMs()
        store.saveLibrary()
        store.saveConfig()
        onLibraryUpdate(finalList)

        if store.config.autoMatch {
            let needIndices = finalList.indices.filter { idx in
                let it = finalList[idx]
                if it.manualLocked { return false }
                if let m = it.meta, !MetadataService.isMetaConsistentWithLocal(item: it, meta: m) { return true }
                return it.meta == nil || store.resolveLocalCoverPath(for: it) == nil
            }
            if !needIndices.isEmpty {
                progress.phase = "正在精准匹配影视海报…"
                progress.totalItems = needIndices.count
                for (step, idx) in needIndices.enumerated() {
                    try Task.checkCancellation()
                    if let m = finalList[idx].meta, !MetadataService.isMetaConsistentWithLocal(item: finalList[idx], meta: m) {
                        finalList[idx].title = finalList[idx].rawTitle.isEmpty ? finalList[idx].title : finalList[idx].rawTitle
                        finalList[idx].meta = nil
                        finalList[idx].cover = ""
                        finalList[idx].coverRemote = ""
                    }
                    progress.detail = "(\(step + 1)/\(needIndices.count)) \(finalList[idx].title)"
                    onProgress(progress)
                    _ = await meta.matchAndApply(item: &finalList[idx])
                    progress.matchedCount = step + 1
                    onProgress(progress)
                    store.library = finalList
                    store.saveLibrary()
                    onLibraryUpdate(finalList)
                }
            }
        }

        let deduped = Self.mergeDuplicatesByMeta(finalList)
        if deduped.count != finalList.count {
            finalList = deduped
            store.library = finalList
            store.saveLibrary()
            onLibraryUpdate(finalList)
        }

        progress.running = false
        progress.phase = "智能归类完成"
        progress.detail = totalFilteredNoise > 0
            ? "共归类 \(finalList.count) 部影视（自动过滤 \(totalFilteredNoise) 个花絮/非影视/碎片）"
            : "共收录 \(finalList.count) 部影视作品"
        onProgress(progress)
        return finalList
    }

    private static func mergeDuplicatesByMeta(_ items: [MediaItem]) -> [MediaItem] {
        var working = items
        var absorbed: Set<Int> = []

        // Pass 1: Sibling obfuscated mask unification (never absorb manually locked items)
        for i in 0..<working.count {
            if working[i].meta != nil || working[i].manualLocked { continue }
            let raw = working[i].rawTitle.isEmpty ? working[i].title : working[i].rawTitle
            for j in 0..<working.count {
                if i == j || absorbed.contains(j) { continue }
                guard let tMeta = working[j].meta, !tMeta.title.isEmpty,
                      working[j].kind == working[i].kind,
                      MetadataService.matchesWildcardMask(maskedLocalTitle: raw, candTitle: tMeta.title) else { continue }
                if let uy = working[i].year, let ty = working[j].year, abs(uy - ty) > 6 { continue }
                if working[i].kind == "tv" && hasSeasonOverlap(working[j], working[i]) { continue }
                mergeIntoTarget(&working[j], from: working[i])
                absorbed.insert(i)
                break
            }
        }

        // Pass 2: Merge by DoubanId OR multi-season base TV series title
        var idxByMeta: [String: Int] = [:]
        var idxByTvBase: [String: Int] = [:]
        var out: [MediaItem] = []

        for i in 0..<working.count {
            if absorbed.contains(i) { continue }
            let it = working[i]
            let mid = it.meta?.doubanId ?? ""
            if mid.isEmpty {
                out.append(it)
                continue
            }
            let mk = "\(it.kind):\(mid)"
            if let existingIdx = idxByMeta[mk] {
                mergeIntoTarget(&out[existingIdx], from: it)
                continue
            }
            if it.kind == "tv", let mt = it.meta?.title, !mt.isEmpty {
                let baseSeries = MediaParser.normalizeKey(MetadataService.stripSeasonSuffix(mt))
                if baseSeries.count >= 2, let tvIdx = idxByTvBase[baseSeries],
                   !hasSeasonOverlap(out[tvIdx], it),
                   (out[tvIdx].year == nil || it.year == nil || abs(out[tvIdx].year! - it.year!) <= 8) {
                    mergeIntoTarget(&out[tvIdx], from: it)
                    idxByMeta[mk] = tvIdx
                    continue
                }
                if baseSeries.count >= 2 && idxByTvBase[baseSeries] == nil {
                    idxByTvBase[baseSeries] = out.count
                }
            }
            idxByMeta[mk] = out.count
            out.append(it)
        }
        return out
    }

    private static func hasSeasonOverlap(_ a: MediaItem, _ b: MediaItem) -> Bool {
        let sa = Set(a.files.compactMap { $0.season })
        return b.files.contains { if let s = $0.season { return sa.contains(s) } else { return false } }
    }

    private static func mergeIntoTarget(_ target: inout MediaItem, from src: MediaItem) {
        let preferSrcMeta: Bool
        if let sm = src.meta {
            if let tm = target.meta {
                preferSrcMeta = (sm.source == "douban" && tm.source != "douban") || (sm.detailLoaded && !tm.detailLoaded)
            } else {
                preferSrcMeta = true
            }
        } else {
            preferSrcMeta = false
        }
        if preferSrcMeta {
            target.meta = src.meta
            if !src.cover.isEmpty { target.cover = src.cover }
            if !src.coverRemote.isEmpty { target.coverRemote = src.coverRemote }
        }

        var seenFids = Set(target.files.map { $0.fid })
        for f in src.files where !seenFids.contains(f.fid) {
            seenFids.insert(f.fid)
            target.files.append(f)
        }
        if target.kind == "tv" {
            target.files = MediaParser.deduplicateTvEpisodes(target.files)
            target.files.sort { a, b in
                let sa = a.season ?? 1, sb = b.season ?? 1
                if sa != sb { return sa < sb }
                return (a.episode ?? 0) < (b.episode ?? 0)
            }
            let seasons = Set(target.files.compactMap { $0.season })
            if seasons.count >= 2, let mt = target.meta?.title, !mt.isEmpty {
                let stripped = MetadataService.stripSeasonSuffix(mt)
                if !stripped.isEmpty { target.title = stripped }
            } else if preferSrcMeta, let mt = target.meta?.title, !mt.isEmpty {
                target.title = mt
            }
            if let sy = src.year {
                if target.year == nil || sy < target.year! { target.year = sy }
            }
        } else {
            target.files.sort { $0.size > $1.size }
        }
        if let first = target.files.first { target.defaultFid = first.fid }

        var seenSubs = Set(target.subtitles.map { $0.fid })
        for s in src.subtitles where !seenSubs.contains(s.fid) {
            seenSubs.insert(s.fid)
            target.subtitles.append(s)
        }
        if src.manualLocked { target.manualLocked = true }
        if target.defaultSubtitle.isEmpty, let firstSub = target.subtitles.first {
            target.defaultSubtitle = firstSub.fid
        }
    }

    public func enrichUnmatched(
        onProgress: @escaping @Sendable (ScanProgress) -> Void,
        onLibraryUpdate: @escaping @Sendable ([MediaItem]) -> Void
    ) async -> [MediaItem] {
        var list = store.library
        let targets = list.indices.filter { idx in
            let it = list[idx]
            if it.manualLocked { return false }
            if let m = it.meta, !MetadataService.isMetaConsistentWithLocal(item: it, meta: m) { return true }
            return it.meta == nil || store.resolveLocalCoverPath(for: it) == nil
        }
        guard !targets.isEmpty else { return list }

        var progress = ScanProgress(
            running: true,
            phase: "正在自动补全海报…",
            detail: "",
            matchedCount: 0,
            totalItems: targets.count
        )
        onProgress(progress)

        for (step, idx) in targets.enumerated() {
            if Task.isCancelled { break }
            if let m = list[idx].meta, !MetadataService.isMetaConsistentWithLocal(item: list[idx], meta: m) {
                list[idx].title = list[idx].rawTitle.isEmpty ? list[idx].title : list[idx].rawTitle
                list[idx].meta = nil
                list[idx].cover = ""
                list[idx].coverRemote = ""
            }
            progress.detail = "(\(step + 1)/\(targets.count)) \(list[idx].title)"
            progress.matchedCount = step + 1
            onProgress(progress)
            if await meta.matchAndApply(item: &list[idx]) {
                store.library = list
                store.saveLibrary()
                onLibraryUpdate(list)
            }
        }

        let deduped = Self.mergeDuplicatesByMeta(list)
        if deduped.count != list.count {
            list = deduped
            store.library = list
            store.saveLibrary()
            onLibraryUpdate(list)
        }

        progress.running = false
        progress.phase = "海报补全完成"
        onProgress(progress)
        return list
    }
}
