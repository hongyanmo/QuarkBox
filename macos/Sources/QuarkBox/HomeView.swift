import SwiftUI

struct HomeView: View {
    @EnvironmentObject var app: AppState

    @State private var heroIndex: Int = 0
    private let heroTimer = Timer.publish(every: 7, on: .main, in: .common).autoconnect()

    private var heroSlides: [MediaItem] {
        let withMeta = app.items.filter { $0.meta != nil && (!$0.cover.isEmpty || !$0.coverRemote.isEmpty) }
        let sorted = (withMeta.isEmpty ? app.items : withMeta).sorted { $0.displayRating > $1.displayRating }
        return Array(sorted.prefix(5))
    }

    private var movies: [MediaItem] { app.items.filter { $0.kind == "movie" } }
    private var shows: [MediaItem] { app.items.filter { $0.kind == "tv" } }
    private var topRated: [MediaItem] { app.items.filter { $0.displayRating >= 7.5 }.sorted { $0.displayRating > $1.displayRating } }

    var body: some View {
        ScrollView(.vertical, showsIndicators: true) {
            if app.items.isEmpty {
                emptyOnboarding
            } else {
                VStack(alignment: .leading, spacing: 32) {
                    if !heroSlides.isEmpty {
                        heroBanner
                    }

                    let cw = app.continueWatching
                    if !cw.isEmpty {
                        continueWatchingShelf(entries: cw)
                    }

                    posterShelf(title: "最近收录", items: Array(app.items.prefix(18)))

                    if !topRated.isEmpty {
                        posterShelf(title: "高分必看", items: Array(topRated.prefix(18)))
                    }

                    if !movies.isEmpty {
                        posterShelf(title: "精选电影", items: Array(movies.prefix(18)))
                    }

                    if !shows.isEmpty {
                        posterShelf(title: "热门剧集", items: Array(shows.prefix(18)))
                    }
                }
                .padding(.bottom, 56)
            }
        }
        .background(CinemaTheme.bg)
        .onReceive(heroTimer) { _ in
            if heroSlides.count > 1 && app.playingSession == nil && app.selectedItem == nil {
                withAnimation(.easeInOut(duration: 0.5)) {
                    heroIndex = (heroIndex + 1) % heroSlides.count
                }
            }
        }
    }

    private var emptyOnboarding: some View {
        VStack(spacing: 18) {
            Spacer().frame(height: 110)
            BrandMarkView(size: 56)
            Text("片库还是空的")
                .font(.system(size: 24, weight: .bold))
                .foregroundColor(CinemaTheme.ivory)
            Text("选择你夸克网盘里存放电影或剧集的文件夹，QuarkBox 会自动整理海报、评分、分季与外挂字幕。")
                .font(.system(size: 14))
                .foregroundColor(CinemaTheme.muted)
                .multilineTextAlignment(.center)
                .frame(maxWidth: 440)
            HStack(spacing: 14) {
                Button {
                    app.showFolderPicker = true
                } label: {
                    Label("选择网盘文件夹", systemImage: "folder.badge.plus")
                }
                .buttonStyle(PrimaryAmberButtonStyle())

                Button {
                    app.startScan()
                } label: {
                    Label("扫描全部文件", systemImage: "arrow.triangle.2.circlepath")
                }
                .buttonStyle(GlassPillButtonStyle())
            }
            .padding(.top, 8)
            Spacer()
        }
        .frame(maxWidth: .infinity)
        .padding(40)
    }

    private var heroBanner: some View {
        let safeIdx = min(heroIndex, max(0, heroSlides.count - 1))
        let item = heroSlides[safeIdx]

        return ZStack(alignment: .bottomLeading) {
            GeometryReader { geo in
                PosterImageView(item: item, store: app.store, cornerRadius: 0)
                    .frame(width: geo.size.width, height: geo.size.height)
                    .blur(radius: 26)
                    .scaleEffect(1.08)
                    .opacity(0.45)
            }
            .clipped()

            LinearGradient(
                colors: [CinemaTheme.bg.opacity(0.15), CinemaTheme.bg.opacity(0.75), CinemaTheme.bg],
                startPoint: .top,
                endPoint: .bottom
            )
            LinearGradient(
                colors: [CinemaTheme.bg.opacity(0.92), CinemaTheme.bg.opacity(0.35), Color.clear],
                startPoint: .leading,
                endPoint: .trailing
            )

            HStack(alignment: .bottom, spacing: 32) {
                VStack(alignment: .leading, spacing: 14) {
                    HStack(spacing: 8) {
                        if item.displayRating > 0 {
                            Label(String(format: "%.1f", item.displayRating), systemImage: "star.fill")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(Color(hex: 0x090A0F))
                                .padding(.horizontal, 9)
                                .padding(.vertical, 4)
                                .background(CinemaTheme.amber)
                                .clipShape(Capsule())
                        }
                        if let yr = item.displayYear {
                            chip("\(yr)")
                        }
                        if !item.primaryQuality.label.isEmpty {
                            chip(item.primaryQuality.label, highlight: true)
                        }
                        chip(item.kind == "tv" ? "剧集 · \(item.files.count)集" : "电影")
                    }

                    Text(item.displayTitle)
                        .font(.system(size: 38, weight: .bold))
                        .foregroundColor(CinemaTheme.ivory)
                        .lineLimit(2)

                    if let genres = item.meta?.genres, !genres.isEmpty {
                        Text(genres.prefix(4).joined(separator: "  ·  "))
                            .font(.system(size: 13.5, weight: .medium))
                            .foregroundColor(CinemaTheme.amber.opacity(0.9))
                    }

                    if let intro = item.meta?.intro, !intro.isEmpty {
                        Text(intro)
                            .font(.system(size: 14))
                            .foregroundColor(CinemaTheme.text.opacity(0.82))
                            .lineLimit(3)
                            .lineSpacing(4)
                            .frame(maxWidth: 560, alignment: .leading)
                    }

                    HStack(spacing: 12) {
                        Button {
                            app.play(item: item)
                        } label: {
                            Label("立即播放", systemImage: "play.fill")
                        }
                        .buttonStyle(PrimaryAmberButtonStyle())

                        Button {
                            app.openItem(item)
                        } label: {
                            Label("影片详情", systemImage: "info.circle")
                        }
                        .buttonStyle(GlassPillButtonStyle())
                    }
                    .padding(.top, 4)
                }

                Spacer()

                PosterImageView(item: item, store: app.store, cornerRadius: 14)
                    .frame(width: 170, height: 252)
                    .overlay(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .stroke(Color.white.opacity(0.18), lineWidth: 1)
                    )
                    .shadow(color: Color.black.opacity(0.65), radius: 24, y: 12)
                    .onTapGesture { app.openItem(item) }
            }
            .padding(.horizontal, 36)
            .padding(.bottom, 34)
            .padding(.top, 92)

            // Slide dots
            if heroSlides.count > 1 {
                HStack(spacing: 6) {
                    ForEach(0..<heroSlides.count, id: \.self) { idx in
                        Capsule()
                            .fill(idx == safeIdx ? CinemaTheme.amber : Color.white.opacity(0.3))
                            .frame(width: idx == safeIdx ? 22 : 7, height: 6)
                            .onTapGesture {
                                withAnimation(.easeInOut(duration: 0.25)) { heroIndex = idx }
                            }
                    }
                }
                .padding(.leading, 36)
                .padding(.bottom, 10)
            }
        }
        .frame(height: 430)
    }

    private func continueWatchingShelf(entries: [ContinueWatchingEntry]) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("继续观看")
                .font(.system(size: 19, weight: .bold))
                .foregroundColor(CinemaTheme.ivory)
                .padding(.horizontal, 36)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 16) {
                    ForEach(entries) { entry in
                        ContinueCard(item: entry.item, file: entry.file, progress: entry.progress, store: app.store) {
                            app.play(item: entry.item, file: entry.file)
                        }
                    }
                }
                .padding(.horizontal, 36)
            }
        }
    }

    private func posterShelf(title: String, items: [MediaItem]) -> some View {
        PosterShelfRow(title: title, items: items, store: app.store) {
            app.activeTab = .library
        } onOpen: { it in
            app.openItem(it)
        } onPlay: { it in
            app.play(item: it)
        }
    }

    private func chip(_ text: String, highlight: Bool = false) -> some View {
        Text(text)
            .font(.system(size: 11.5, weight: .semibold))
            .foregroundColor(highlight ? CinemaTheme.amber : CinemaTheme.text)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(highlight ? CinemaTheme.amberSoft : Color.white.opacity(0.1))
            .clipShape(Capsule())
    }
}

struct PosterShelfRow: View {
    let title: String
    let items: [MediaItem]
    let store: AppStore
    let onMore: () -> Void
    let onOpen: (MediaItem) -> Void
    let onPlay: (MediaItem) -> Void

    @State private var anchorIdx: Int = 0

    var body: some View {
        ScrollViewReader { proxy in
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 8) {
                    Text(title)
                        .font(.system(size: 19, weight: .bold))
                        .foregroundColor(CinemaTheme.ivory)
                    Spacer()

                    if items.count > 4 {
                        Button {
                            anchorIdx = max(0, anchorIdx - 3)
                            withAnimation(.easeOut(duration: 0.28)) {
                                proxy.scrollTo(items[anchorIdx].id, anchor: .leading)
                            }
                        } label: {
                            Image(systemName: "chevron.left")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(CinemaTheme.muted)
                                .frame(width: 28, height: 28)
                                .background(CinemaTheme.surface)
                                .clipShape(Circle())
                        }
                        .buttonStyle(.plain)

                        Button {
                            anchorIdx = min(max(0, items.count - 1), anchorIdx + 3)
                            withAnimation(.easeOut(duration: 0.28)) {
                                proxy.scrollTo(items[anchorIdx].id, anchor: .leading)
                            }
                        } label: {
                            Image(systemName: "chevron.right")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(CinemaTheme.muted)
                                .frame(width: 28, height: 28)
                                .background(CinemaTheme.surface)
                                .clipShape(Circle())
                        }
                        .buttonStyle(.plain)
                    }

                    Button("查看全部 ›", action: onMore)
                        .buttonStyle(.plain)
                        .font(.system(size: 13, weight: .medium))
                        .foregroundColor(CinemaTheme.muted)
                        .padding(.leading, 6)
                }
                .padding(.horizontal, 36)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 18) {
                        ForEach(items) { item in
                            PosterCard(item: item, store: store) {
                                onOpen(item)
                            } onPlay: {
                                onPlay(item)
                            }
                            .id(item.id)
                        }
                    }
                    .padding(.horizontal, 36)
                    .padding(.vertical, 6)
                }
            }
        }
    }
}

struct PosterCard: View {
    let item: MediaItem
    let store: AppStore
    let onOpen: () -> Void
    let onPlay: () -> Void

    @State private var hovering = false

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ZStack {
                PosterImageView(item: item, store: store, cornerRadius: 12)
                    .frame(width: 158, height: 234)

                // Top badges
                VStack {
                    HStack {
                        if !item.primaryQuality.resolution.isEmpty {
                            Text(item.primaryQuality.resolution)
                                .font(.system(size: 10, weight: .bold))
                                .foregroundColor(Color(hex: 0x090A0F))
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(CinemaTheme.amber)
                                .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
                        }
                        Spacer()
                        if item.displayRating > 0 {
                            Text(String(format: "%.1f", item.displayRating))
                                .font(.system(size: 11, weight: .bold))
                                .foregroundColor(CinemaTheme.amber)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(Color.black.opacity(0.72))
                                .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
                        }
                    }
                    .padding(8)
                    Spacer()
                }

                // Hover play button
                if hovering {
                    Color.black.opacity(0.35)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    Button(action: onPlay) {
                        Image(systemName: "play.fill")
                            .font(.system(size: 20, weight: .bold))
                            .foregroundColor(Color(hex: 0x090A0F))
                            .frame(width: 48, height: 48)
                            .background(CinemaTheme.amber)
                            .clipShape(Circle())
                            .shadow(color: CinemaTheme.amber.opacity(0.45), radius: 12)
                    }
                    .buttonStyle(.plain)
                }
            }
            .frame(width: 158, height: 234)
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(hovering ? CinemaTheme.amber.opacity(0.85) : CinemaTheme.line, lineWidth: hovering ? 1.5 : 1)
            )
            .shadow(color: hovering ? CinemaTheme.amber.opacity(0.18) : Color.black.opacity(0.35), radius: hovering ? 16 : 8, y: hovering ? 8 : 4)
            .offset(y: hovering ? -5 : 0)
            .scaleEffect(hovering ? 1.025 : 1.0)
            .animation(.easeOut(duration: 0.2), value: hovering)

            Text(item.displayTitle)
                .font(.system(size: 13.5, weight: .semibold))
                .foregroundColor(CinemaTheme.ivory)
                .lineLimit(1)
                .frame(width: 158, alignment: .leading)

            HStack(spacing: 6) {
                if let yr = item.displayYear {
                    Text("\(yr)")
                }
                if item.kind == "tv" {
                    Text("· \(item.files.count)集")
                } else if !item.subtitles.isEmpty {
                    Text("· 外挂字幕")
                }
            }
            .font(.system(size: 11.5))
            .foregroundColor(CinemaTheme.muted)
        }
        .contentShape(Rectangle())
        .onHover { hovering = $0 }
        .onTapGesture(perform: onOpen)
    }
}

struct ContinueCard: View {
    let item: MediaItem
    let file: MediaFile
    let progress: FileProgress
    let store: AppStore
    let onPlay: () -> Void

    @State private var hovering = false

    private var pct: Double {
        guard progress.duration > 0 else { return 0 }
        return max(0.02, min(1.0, progress.time / progress.duration))
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ZStack(alignment: .bottomLeading) {
                PosterImageView(item: item, store: store, cornerRadius: 12)
                    .frame(width: 264, height: 148)

                LinearGradient(
                    colors: [Color.clear, Color.black.opacity(0.8)],
                    startPoint: .center,
                    endPoint: .bottom
                )
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))

                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text(item.kind == "tv" ? file.episodeLabel : "上次观看到 \(JsonHelper.formatTime(progress.time))")
                            .font(.system(size: 11.5, weight: .medium))
                            .foregroundColor(CinemaTheme.text)
                        Spacer()
                        Image(systemName: "play.circle.fill")
                            .font(.system(size: 24))
                            .foregroundColor(CinemaTheme.amber)
                    }

                    GeometryReader { geo in
                        ZStack(alignment: .leading) {
                            Capsule().fill(Color.white.opacity(0.22))
                            Capsule().fill(CinemaTheme.amber)
                                .frame(width: geo.size.width * CGFloat(pct))
                        }
                    }
                    .frame(height: 3.5)
                }
                .padding(12)
            }
            .frame(width: 264, height: 148)
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(hovering ? CinemaTheme.amber.opacity(0.8) : CinemaTheme.line, lineWidth: 1)
            )
            .scaleEffect(hovering ? 1.02 : 1.0)
            .animation(.easeOut(duration: 0.15), value: hovering)

            Text(item.displayTitle)
                .font(.system(size: 13.5, weight: .semibold))
                .foregroundColor(CinemaTheme.ivory)
                .lineLimit(1)
                .frame(width: 264, alignment: .leading)
        }
        .contentShape(Rectangle())
        .onHover { hovering = $0 }
        .onTapGesture(perform: onPlay)
    }
}
