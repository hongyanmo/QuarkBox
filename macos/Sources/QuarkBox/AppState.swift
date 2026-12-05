import SwiftUI
import AppKit

public enum AppTab: String, CaseIterable {
    case home = "精选"
    case library = "片库"
    case settings = "设置"
}

public struct PlaybackSession: Equatable {
    public var item: MediaItem
    public var file: MediaFile
}

public struct ContinueWatchingEntry: Identifiable {
    public var id: String { item.id }
    public let item: MediaItem
    public let file: MediaFile
    public let progress: FileProgress
}

@MainActor
public final class AppState: ObservableObject {
    public let store: AppStore
    public let quark: QuarkClient
    public let net115: Netdisk115Client
    public let metaService: MetadataService
    public let scanner: LibraryScanner

    @Published public var isLoggedIn: Bool = false
    @Published public var quarkLoggedIn: Bool = false
    @Published public var net115LoggedIn: Bool = false
    @Published public var checkingAuth: Bool = true
    @Published public var user: QuarkUser?
    @Published public var member: QuarkMember?
    @Published public var user115: QuarkUser?
    @Published public var member115: QuarkMember?
    @Published public var scanRoots: [ScanRoot] = []
    @Published public var autoMatch: Bool = true
    @Published public var preferOriginalStream: Bool = false

    @Published public var items: [MediaItem] = []
    @Published public var progressMap: [String: ItemProgress] = [:]

    @Published public var activeTab: AppTab = .home
    @Published public var selectedItem: MediaItem?
    @Published public var playingSession: PlaybackSession?

    @Published public var scanProgress: ScanProgress = ScanProgress()
    @Published public var toastMessage: String = ""
    @Published public var showSearch: Bool = false
    @Published public var showFolderPicker: Bool = false
    @Published public var folderPickerProvider: String = "quark"
    @Published public var showCookieSheet: Bool = false
    @Published public var cookieSheetProvider: String = "quark"
    @Published public var show115QrSheet: Bool = false
    @Published public var rematchTarget: MediaItem?
    @Published public var checkingUpdate: Bool = false
    @Published public var availableUpdate: AppUpdateInfo?

    private var scanTask: Task<Void, Never>?
    private var toastTask: Task<Void, Never>?

    public init() {
        let s = AppStore()
        let q = QuarkClient(store: s)
        let n115 = Netdisk115Client(store: s)
        let m = MetadataService(store: s)
        let sc = LibraryScanner(store: s, quark: q, net115: n115, meta: m)
        self.store = s
        self.quark = q
        self.net115 = n115
        self.metaService = m
        self.scanner = sc

        self.user = s.config.user
        self.member = s.config.member
        self.user115 = s.config.user115
        self.member115 = s.config.member115
        self.scanRoots = s.config.scanRoots
        self.autoMatch = s.config.autoMatch
        self.preferOriginalStream = s.config.preferOriginalStream
        self.items = s.library
        self.progressMap = s.progress
        self.quarkLoggedIn = q.hasCookie
        self.net115LoggedIn = n115.hasAuth
        self.isLoggedIn = q.hasCookie || n115.hasAuth
    }

    public func bootstrap() async {
        checkingAuth = true
        if quark.hasCookie {
            quarkLoggedIn = true
            do {
                let (u, m) = try await quark.validateAndSave()
                user = u
                member = m
            } catch QuarkError.authExpired(let msg) {
                quarkLoggedIn = false
                showToast(msg)
            } catch {
                // Keep cached session when offline
            }
        } else {
            quarkLoggedIn = false
        }

        if net115.hasAuth {
            net115LoggedIn = true
            do {
                let (u115, m115) = try await net115.validateAndSave()
                user115 = u115
                member115 = m115
            } catch Netdisk115Error.authExpired(let msg) {
                net115LoggedIn = false
                showToast(msg)
            } catch {
                // Keep cached session when offline
            }
        } else {
            net115LoggedIn = false
        }

        isLoggedIn = quarkLoggedIn || net115LoggedIn
        checkingAuth = false
        if isLoggedIn && autoMatch && !items.isEmpty {
            let hasMissing = items.contains { !$0.manualLocked && ($0.meta == nil || store.resolveLocalCoverPath(for: $0) == nil) }
            if hasMissing {
                enrichUnmatched()
            }
        }
    }

    public func onLoginSuccess(provider: String = "quark") {
        user = store.config.user
        member = store.config.member
        user115 = store.config.user115
        member115 = store.config.member115
        scanRoots = store.config.scanRoots
        quarkLoggedIn = quark.hasCookie
        net115LoggedIn = net115.hasAuth
        isLoggedIn = quarkLoggedIn || net115LoggedIn
        activeTab = .home
        if provider == "115" {
            showToast("115 网盘已连接，欢迎 \(user115?.nickname ?? "115 用户")")
        } else {
            showToast("欢迎回来，\(user?.nickname ?? "夸克用户")")
        }
        if items.isEmpty {
            if scanRoots.isEmpty {
                folderPickerProvider = provider
                showFolderPicker = true
            } else {
                startScan()
            }
        }
    }

    public func loginWithCookie(_ rawCookie: String, provider: String = "quark") async throws {
        let trimmed = rawCookie.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { throw QuarkError.apiError("Cookie 不能为空") }
        if provider == "115" {
            net115.setCookie(trimmed, persist: true)
            do {
                let (u, m) = try await net115.validateAndSave()
                user115 = u
                member115 = m
                net115LoggedIn = true
                isLoggedIn = true
                showCookieSheet = false
                onLoginSuccess(provider: "115")
            } catch {
                net115.clearAuth()
                throw error
            }
        } else {
            quark.setCookie(trimmed, persist: true)
            do {
                let (u, m) = try await quark.validateAndSave()
                user = u
                member = m
                quarkLoggedIn = true
                isLoggedIn = true
                showCookieSheet = false
                onLoginSuccess(provider: "quark")
            } catch {
                quark.clearAuth()
                throw error
            }
        }
    }

    public func logout() {
        cancelScan()
        playingSession = nil
        selectedItem = nil
        quark.clearAuth()
        user = nil
        member = nil
        scanRoots = store.config.scanRoots
        quarkLoggedIn = false
        isLoggedIn = quarkLoggedIn || net115LoggedIn
        showToast("已退出当前夸克账号")
    }

    public func logout115() {
        cancelScan()
        playingSession = nil
        selectedItem = nil
        net115.clearAuth()
        user115 = nil
        member115 = nil
        scanRoots = store.config.scanRoots
        net115LoggedIn = false
        isLoggedIn = quarkLoggedIn || net115LoggedIn
        showToast("已断开 115 网盘")
    }

    public func showToast(_ msg: String) {
        toastTask?.cancel()
        toastMessage = msg
        toastTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 2_800_000_000)
            guard !Task.isCancelled else { return }
            self?.toastMessage = ""
        }
    }

    public func checkForUpdate() {
        guard !checkingUpdate else { return }
        checkingUpdate = true
        showToast("正在检查 GitHub 最新版本…")
        Task { [weak self] in
            guard let self = self else { return }
            do {
                let info = try await UpdateService.checkForUpdate()
                self.checkingUpdate = false
                if info.hasUpdate {
                    self.availableUpdate = info
                } else {
                    self.showToast("当前已是最新版本 (v\(UpdateService.currentVersion))")
                }
            } catch {
                self.checkingUpdate = false
                self.showToast("检查更新失败：\(error.localizedDescription)")
            }
        }
    }

    public func startScan() {
        guard !scanProgress.running else { return }
        scanTask = Task { [weak self] in
            guard let self = self else { return }
            do {
                let updated = try await self.scanner.scanAll(
                    onProgress: { prog in
                        Task { @MainActor in self.scanProgress = prog }
                    },
                    onLibraryUpdate: { liveItems in
                        Task { @MainActor in
                            self.items = liveItems
                            self.refreshSelectedItem()
                        }
                    }
                )
                self.items = updated
                self.refreshSelectedItem()
                self.showToast("扫描完成，共 \(updated.count) 部影视")
            } catch is CancellationError {
                self.scanProgress.running = false
                self.showToast("已取消扫描")
            } catch {
                self.scanProgress.running = false
                self.showToast("扫描失败：\(error.localizedDescription)")
            }
        }
    }

    public func cancelScan() {
        scanTask?.cancel()
        scanTask = nil
        scanProgress.running = false
    }

    public func enrichUnmatched() {
        guard !scanProgress.running else { return }
        scanTask = Task { [weak self] in
            guard let self = self else { return }
            let updated = await self.scanner.enrichUnmatched(
                onProgress: { prog in
                    Task { @MainActor in self.scanProgress = prog }
                },
                onLibraryUpdate: { liveItems in
                    Task { @MainActor in
                        self.items = liveItems
                        self.refreshSelectedItem()
                    }
                }
            )
            self.items = updated
            self.refreshSelectedItem()
            self.showToast("海报与资料补全完成")
        }
    }

    public func setAutoMatch(_ enabled: Bool) {
        autoMatch = enabled
        store.config.autoMatch = enabled
        store.saveConfig()
    }

    public func setPreferOriginalStream(_ enabled: Bool) {
        preferOriginalStream = enabled
        store.config.preferOriginalStream = enabled
        store.saveConfig()
    }

    public func addScanRoot(_ root: ScanRoot) {
        if !scanRoots.contains(where: { $0.provider == root.provider && $0.fid == root.fid }) {
            scanRoots.append(root)
            store.config.scanRoots = scanRoots
            store.saveConfig()
            showToast("已添加目录「\(root.name)」")
        }
    }

    public func removeScanRoot(id: String) {
        scanRoots.removeAll { $0.id == id }
        store.config.scanRoots = scanRoots
        store.saveConfig()
    }

    public func clearLibrary() {
        items = []
        selectedItem = nil
        store.library = []
        store.saveLibrary()
        showToast("已清空本地片库缓存")
    }

    public func applyManualTitleLock(itemId: String, title: String, year: Int?, kind: String) {
        guard let idx = items.firstIndex(where: { $0.id == itemId }) else { return }
        var target = items[idx]
        target.title = title
        if let y = year { target.year = y }
        target.kind = kind
        target.category = (kind == "tv") ? "tv" : "movie"
        target.manualLocked = true
        target.updatedAt = JsonHelper.nowMs()
        items[idx] = target
        store.library = items
        store.saveLibrary()
        refreshSelectedItem()
        showToast("已保存本地片名《\(target.displayTitle)》并永久锁定")
    }

    public func unlockManualItem(itemId: String) {
        guard let idx = items.firstIndex(where: { $0.id == itemId }) else { return }
        items[idx].manualLocked = false
        items[idx].updatedAt = JsonHelper.nowMs()
        store.library = items
        store.saveLibrary()
        refreshSelectedItem()
        showToast("已解除手动锁定")
    }

    public func applyRematch(itemId: String, result: MetaSearchResult, kindOverride: String? = nil) async {
        guard let idx = items.firstIndex(where: { $0.id == itemId }) else { return }
        var target = items[idx]
        if let k = kindOverride, !k.isEmpty { target.kind = k }
        await metaService.applySearchResult(result, to: &target)
        if let k = kindOverride, !k.isEmpty { target.kind = k }
        target.manualLocked = true
        items[idx] = target
        store.library = items
        store.saveLibrary()
        refreshSelectedItem()
        showToast("已更新并锁定为《\(target.displayTitle)》")
    }

    public func refreshItemMeta(_ item: MediaItem) async {
        guard let idx = items.firstIndex(where: { $0.id == item.id }) else { return }
        var target = items[idx]
        showToast("正在重新匹配《\(target.title)》…")
        let ok = await metaService.matchAndApply(item: &target)
        if ok {
            items[idx] = target
            store.library = items
            store.saveLibrary()
            refreshSelectedItem()
            showToast("资料已刷新")
        } else {
            showToast("未找到匹配结果，可尝试手动搜索")
        }
    }

    public func openItem(_ item: MediaItem) {
        selectedItem = item
    }

    public func play(item: MediaItem, file: MediaFile? = nil) {
        let picked: MediaFile?
        if let f = file {
            picked = f
        } else if let lastFid = progressMap[item.id]?.lastFid,
                  let lastFile = item.files.first(where: { $0.fid == lastFid }) {
            picked = lastFile
        } else {
            picked = item.defaultFile
        }
        guard let targetFile = picked else {
            showToast("该条目没有可播放的视频文件")
            return
        }
        playingSession = PlaybackSession(item: item, file: targetFile)
    }

    public func recordProgress(itemId: String, fid: String, time: Double, duration: Double) {
        store.saveProgress(itemId: itemId, fid: fid, time: time, duration: duration)
        progressMap = store.progress
    }

    public func closePlayer() {
        playingSession = nil
        progressMap = store.progress
    }

    public var continueWatching: [ContinueWatchingEntry] {
        var out: [ContinueWatchingEntry] = []
        for it in items {
            guard let ip = progressMap[it.id],
                  let fp = ip.files[ip.lastFid],
                  fp.time > 15,
                  fp.duration <= 0 || fp.time < fp.duration - 25,
                  let file = it.files.first(where: { $0.fid == ip.lastFid }) ?? it.defaultFile else {
                continue
            }
            out.append(ContinueWatchingEntry(item: it, file: file, progress: fp))
        }
        out.sort { $0.progress.at > $1.progress.at }
        return out
    }

    private func refreshSelectedItem() {
        if let cur = selectedItem, let updated = items.first(where: { $0.id == cur.id }) {
            selectedItem = updated
        }
    }
}
