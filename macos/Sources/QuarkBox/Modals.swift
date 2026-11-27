import SwiftUI

struct CookieLoginSheet: View {
    @EnvironmentObject var app: AppState
    @State private var cookieText: String = ""
    @State private var errorText: String = ""
    @State private var busy: Bool = false

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("使用 Cookie 登录夸克网盘")
                .font(.system(size: 18, weight: .bold))
                .foregroundColor(CinemaTheme.ivory)

            Text("在浏览器打开 pan.quark.cn 登录后，打开开发者工具（⌘⌥I）→ 网络 → 任意请求复制请求头里的 Cookie 粘贴到下方：")
                .font(.system(size: 12.5))
                .foregroundColor(CinemaTheme.muted)
                .lineSpacing(3)

            TextEditor(text: $cookieText)
                .font(.system(size: 12, design: .monospaced))
                .frame(height: 110)
                .padding(8)
                .background(CinemaTheme.bg)
                .clipShape(RoundedRectangle(cornerRadius: 10))
                .overlay(RoundedRectangle(cornerRadius: 10).stroke(CinemaTheme.lineStrong, lineWidth: 1))

            if !errorText.isEmpty {
                Text(errorText)
                    .font(.system(size: 12.5))
                    .foregroundColor(CinemaTheme.danger)
            }

            HStack {
                Spacer()
                Button("取消") { app.showCookieSheet = false }
                    .buttonStyle(GlassPillButtonStyle(compact: true))
                Button(busy ? "验证中…" : "验证并登录") {
                    busy = true
                    errorText = ""
                    Task {
                        do {
                            try await app.loginWithCookie(cookieText)
                        } catch {
                            errorText = error.localizedDescription
                        }
                        busy = false
                    }
                }
                .buttonStyle(PrimaryAmberButtonStyle(compact: true))
                .disabled(busy || cookieText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
        }
        .padding(24)
        .frame(width: 500)
        .background(CinemaTheme.surface)
    }
}

struct FolderPickerSheet: View {
    @EnvironmentObject var app: AppState

    struct Crumb: Identifiable {
        let id: String
        let name: String
    }

    @State private var crumbs: [Crumb] = [Crumb(id: "0", name: "全部文件")]
    @State private var folders: [QuarkFileEntry] = []
    @State private var loading: Bool = true
    @State private var errorMsg: String = ""

    private var currentCrumb: Crumb { crumbs.last ?? Crumb(id: "0", name: "全部文件") }
    private var currentPath: String {
        "/" + crumbs.dropFirst().map { $0.name }.joined(separator: "/")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Text("选择要收录的夸克网盘目录")
                    .font(.system(size: 18, weight: .bold))
                    .foregroundColor(CinemaTheme.ivory)
                Spacer()
                Button {
                    app.showFolderPicker = false
                } label: {
                    Image(systemName: "xmark")
                        .foregroundColor(CinemaTheme.muted)
                }
                .buttonStyle(.plain)
            }

            // Breadcrumbs
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(Array(crumbs.enumerated()), id: \.element.id) { idx, c in
                        if idx > 0 {
                            Image(systemName: "chevron.right")
                                .font(.system(size: 10))
                                .foregroundColor(CinemaTheme.muted2)
                        }
                        Button(c.name) {
                            crumbs = Array(crumbs.prefix(idx + 1))
                            loadDir(c.id)
                        }
                        .buttonStyle(.plain)
                        .font(.system(size: 12.5, weight: idx == crumbs.count - 1 ? .bold : .regular))
                        .foregroundColor(idx == crumbs.count - 1 ? CinemaTheme.amber : CinemaTheme.muted)
                    }
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(CinemaTheme.bg)
            .clipShape(RoundedRectangle(cornerRadius: 8))

            ZStack {
                if loading {
                    ProgressView("正在读取网盘目录…")
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if !errorMsg.isEmpty {
                    Text(errorMsg)
                        .foregroundColor(CinemaTheme.danger)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if folders.isEmpty {
                    Text("此文件夹下没有子目录")
                        .foregroundColor(CinemaTheme.muted)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    ScrollView {
                        LazyVStack(spacing: 6) {
                            ForEach(folders) { f in
                                HStack {
                                    Image(systemName: "folder.fill")
                                        .foregroundColor(CinemaTheme.amber)
                                    Text(f.name)
                                        .font(.system(size: 13.5))
                                        .foregroundColor(CinemaTheme.ivory)
                                        .lineLimit(1)
                                    Spacer()
                                    Button("选择") {
                                        let p = (currentPath == "/" ? "" : currentPath) + "/" + f.name
                                        app.addScanRoot(ScanRoot(fid: f.fid, name: f.name, path: p))
                                        app.showFolderPicker = false
                                        app.startScan()
                                    }
                                    .buttonStyle(GlassPillButtonStyle(compact: true))
                                }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .background(CinemaTheme.bg.opacity(0.6))
                                .clipShape(RoundedRectangle(cornerRadius: 8))
                                .contentShape(Rectangle())
                                .onTapGesture {
                                    crumbs.append(Crumb(id: f.fid, name: f.name))
                                    loadDir(f.fid)
                                }
                            }
                        }
                    }
                }
            }
            .frame(height: 300)

            HStack {
                Button("收录当前目录「\(currentCrumb.name)」") {
                    app.addScanRoot(ScanRoot(fid: currentCrumb.id, name: currentCrumb.name, path: currentPath))
                    app.showFolderPicker = false
                    app.startScan()
                }
                .buttonStyle(PrimaryAmberButtonStyle(compact: true))
                Spacer()
                Button("关闭") { app.showFolderPicker = false }
                    .buttonStyle(GlassPillButtonStyle(compact: true))
            }
        }
        .padding(22)
        .frame(width: 540)
        .background(CinemaTheme.surface)
        .onAppear { loadDir("0") }
    }

    @MainActor
    private func loadDir(_ fid: String) {
        loading = true
        errorMsg = ""
        Task {
            do {
                let all = try await app.quark.listDir(fid: fid)
                folders = all.filter { $0.isDir }
            } catch {
                errorMsg = error.localizedDescription
            }
            loading = false
        }
    }
}

struct RematchSheet: View {
    @EnvironmentObject var app: AppState
    let target: MediaItem

    @State private var query: String = ""
    @State private var results: [MetaSearchResult] = []
    @State private var searching: Bool = false

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Text("手动匹配海报与影视资料")
                    .font(.system(size: 18, weight: .bold))
                    .foregroundColor(CinemaTheme.ivory)
                Spacer()
                Button {
                    app.rematchTarget = nil
                } label: {
                    Image(systemName: "xmark")
                        .foregroundColor(CinemaTheme.muted)
                }
                .buttonStyle(.plain)
            }

            HStack(spacing: 10) {
                TextField("输入中文或英文片名搜索…", text: $query)
                    .textFieldStyle(.plain)
                    .font(.system(size: 13.5))
                    .foregroundColor(CinemaTheme.ivory)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(CinemaTheme.bg)
                    .clipShape(RoundedRectangle(cornerRadius: 8))
                    .onSubmit { doSearch() }

                Button("搜索") { doSearch() }
                    .buttonStyle(PrimaryAmberButtonStyle(compact: true))
            }

            ZStack {
                if searching {
                    ProgressView("正在搜索豆瓣 / WMDB…")
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if results.isEmpty {
                    Text("输入关键词搜索并选择正确的影片")
                        .foregroundColor(CinemaTheme.muted)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    ScrollView {
                        LazyVStack(spacing: 10) {
                            ForEach(results) { r in
                                HStack(spacing: 12) {
                                    RemoteImageView(urlString: r.img)
                                        .frame(width: 52, height: 74)
                                        .clipShape(RoundedRectangle(cornerRadius: 6))

                                    VStack(alignment: .leading, spacing: 4) {
                                        HStack(spacing: 6) {
                                            Text(r.title)
                                                .font(.system(size: 14, weight: .bold))
                                                .foregroundColor(CinemaTheme.ivory)
                                            if let y = r.year {
                                                Text("(\(y))")
                                                    .font(.system(size: 12))
                                                    .foregroundColor(CinemaTheme.muted)
                                            }
                                            if r.rating > 0 {
                                                Text(String(format: "★ %.1f", r.rating))
                                                    .font(.system(size: 12, weight: .bold))
                                                    .foregroundColor(CinemaTheme.amber)
                                            }
                                        }
                                        if !r.genres.isEmpty {
                                            Text(r.genres.joined(separator: " / "))
                                                .font(.system(size: 12))
                                                .foregroundColor(CinemaTheme.muted)
                                        }
                                    }
                                    Spacer()
                                    Button("应用") {
                                        let id = target.id
                                        app.rematchTarget = nil
                                        Task { await app.applyRematch(itemId: id, result: r) }
                                    }
                                    .buttonStyle(PrimaryAmberButtonStyle(compact: true))
                                }
                                .padding(10)
                                .background(CinemaTheme.bg.opacity(0.65))
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                            }
                        }
                    }
                }
            }
            .frame(height: 340)
        }
        .padding(22)
        .frame(width: 560)
        .background(CinemaTheme.surface)
        .onAppear {
            query = target.displayTitle
            doSearch()
        }
    }

    @MainActor
    private func doSearch() {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return }
        searching = true
        Task {
            results = await app.metaService.search(query: q)
            searching = false
        }
    }
}

struct SearchOverlayView: View {
    @EnvironmentObject var app: AppState
    @State private var query: String = ""
    @FocusState private var focused: Bool

    private var matches: [MediaItem] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if q.isEmpty { return Array(app.items.prefix(8)) }
        return app.items.filter { it in
            it.displayTitle.lowercased().contains(q)
                || it.title.lowercased().contains(q)
                || (it.meta?.originalTitle.lowercased().contains(q) ?? false)
                || (it.meta?.genres.joined(separator: " ").lowercased().contains(q) ?? false)
        }
    }

    var body: some View {
        ZStack {
            Color.black.opacity(0.62)
                .ignoresSafeArea()
                .onTapGesture { app.showSearch = false }

            VStack(spacing: 0) {
                HStack(spacing: 10) {
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 16))
                        .foregroundColor(CinemaTheme.amber)
                    TextField("搜索片库中的电影、剧集或类型… (Esc 关闭)", text: $query)
                        .textFieldStyle(.plain)
                        .font(.system(size: 15))
                        .foregroundColor(CinemaTheme.ivory)
                        .focused($focused)
                    if !query.isEmpty {
                        Button { query = "" } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundColor(CinemaTheme.muted)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(16)

                Divider().background(CinemaTheme.line)

                ScrollView {
                    LazyVStack(spacing: 4) {
                        ForEach(matches.prefix(12)) { it in
                            Button {
                                app.showSearch = false
                                app.openItem(it)
                            } label: {
                                HStack(spacing: 12) {
                                    PosterImageView(item: it, store: app.store, cornerRadius: 6)
                                        .frame(width: 38, height: 54)
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(it.displayTitle)
                                            .font(.system(size: 14, weight: .semibold))
                                            .foregroundColor(CinemaTheme.ivory)
                                        HStack(spacing: 6) {
                                            if let y = it.displayYear { Text("\(y)") }
                                            Text(it.kind == "tv" ? "剧集" : "电影")
                                            if it.displayRating > 0 {
                                                Text(String(format: "★ %.1f", it.displayRating))
                                                    .foregroundColor(CinemaTheme.amber)
                                            }
                                        }
                                        .font(.system(size: 12))
                                        .foregroundColor(CinemaTheme.muted)
                                    }
                                    Spacer()
                                    Image(systemName: "play.circle.fill")
                                        .font(.system(size: 20))
                                        .foregroundColor(CinemaTheme.amber)
                                }
                                .padding(.horizontal, 14)
                                .padding(.vertical, 8)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.vertical, 6)
                }
                .frame(maxHeight: 380)
            }
            .frame(width: 560)
            .background(CinemaTheme.surface)
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .stroke(CinemaTheme.lineStrong, lineWidth: 1)
            )
            .shadow(color: Color.black.opacity(0.65), radius: 30, y: 12)
        }
        .onAppear { focused = true }
    }
}
