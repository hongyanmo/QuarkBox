import SwiftUI

struct DetailView: View {
    @EnvironmentObject var app: AppState
    let item: MediaItem

    @State private var selectedSeason: Int = 1
    @State private var selectedProvider: String = "all" // all | quark | 115
    @State private var hoveredFileId: String = ""

    private var seasons: [Int] {
        let pool = item.displayFiles(providerFilter: selectedProvider)
        let s = Set(pool.map { $0.season ?? 1 })
        return s.sorted()
    }

    private var seasonFiles: [MediaFile] {
        let pool = item.displayFiles(providerFilter: selectedProvider)
        if item.kind != "tv" { return pool }
        let activeSeason = seasons.contains(selectedSeason) ? selectedSeason : (seasons.first ?? 1)
        return pool.filter { ($0.season ?? 1) == activeSeason }
    }

    var body: some View {
        ScrollView(.vertical, showsIndicators: true) {
            VStack(alignment: .leading, spacing: 28) {
                // Top Backdrop Header
                ZStack(alignment: .bottomLeading) {
                    GeometryReader { geo in
                        PosterImageView(item: item, store: app.store, cornerRadius: 0)
                            .frame(width: geo.size.width, height: geo.size.height)
                            .blur(radius: 30)
                            .scaleEffect(1.1)
                            .opacity(0.4)
                    }
                    .clipped()

                    LinearGradient(
                        colors: [CinemaTheme.bg.opacity(0.25), CinemaTheme.bg.opacity(0.85), CinemaTheme.bg],
                        startPoint: .top,
                        endPoint: .bottom
                    )

                    VStack(alignment: .leading, spacing: 20) {
                        Button {
                            app.selectedItem = nil
                        } label: {
                            Label("返回", systemImage: "chevron.left")
                        }
                        .buttonStyle(GlassPillButtonStyle(compact: true))

                        HStack(alignment: .top, spacing: 28) {
                            PosterImageView(item: item, store: app.store, cornerRadius: 14)
                                .frame(width: 210, height: 310)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                                        .stroke(Color.white.opacity(0.18), lineWidth: 1)
                                )
                                .shadow(color: Color.black.opacity(0.65), radius: 24, y: 12)

                            VStack(alignment: .leading, spacing: 14) {
                                Text(item.displayTitle)
                                    .font(.system(size: 32, weight: .bold))
                                    .foregroundColor(CinemaTheme.ivory)

                                if let orig = item.meta?.originalTitle, !orig.isEmpty, orig != item.displayTitle {
                                    Text(orig)
                                        .font(.system(size: 14))
                                        .foregroundColor(CinemaTheme.muted)
                                }

                                HStack(spacing: 8) {
                                    if item.displayRating > 0 {
                                        Label(String(format: "豆瓣 %.1f", item.displayRating), systemImage: "star.fill")
                                            .font(.system(size: 12, weight: .bold))
                                            .foregroundColor(Color(hex: 0x090A0F))
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 4)
                                            .background(CinemaTheme.amber)
                                            .clipShape(Capsule())
                                    }
                                    if item.hasMultipleProviders {
                                        tagChip("夸克 + 115 双源已合并", amber: true)
                                    } else if item.has115 {
                                        tagChip("115 网盘", amber: true)
                                    }
                                    if item.manualLocked { tagChip("已手动锁定") }
                                    if let yr = item.displayYear { tagChip("\(yr)") }
                                    if let dur = item.meta?.durations.first { tagChip(dur) }
                                    if !item.primaryQuality.label.isEmpty { tagChip(item.primaryQuality.label, amber: true) }
                                    if !item.subtitles.isEmpty { tagChip("云端字幕 ×\(item.subtitles.count)") }
                                }

                                if let genres = item.meta?.genres, !genres.isEmpty {
                                    Text((item.meta?.countries ?? []).prefix(2).joined(separator: " / ") + (item.meta?.countries.isEmpty == false ? "  ·  " : "") + genres.joined(separator: " / "))
                                        .font(.system(size: 13.5))
                                        .foregroundColor(CinemaTheme.text.opacity(0.85))
                                }

                                if let intro = item.meta?.intro, !intro.isEmpty {
                                    Text(intro)
                                        .font(.system(size: 13.5))
                                        .foregroundColor(CinemaTheme.muted)
                                        .lineSpacing(4)
                                        .lineLimit(5)
                                        .frame(maxWidth: 660, alignment: .leading)
                                }

                                if let dirs = item.meta?.directors, !dirs.isEmpty {
                                    Text("导演：\(dirs.prefix(3).joined(separator: "、"))")
                                        .font(.system(size: 12.5))
                                        .foregroundColor(CinemaTheme.muted)
                                }
                                if let actors = item.meta?.actors, !actors.isEmpty {
                                    Text("主演：\(actors.prefix(8).joined(separator: "、"))")
                                        .font(.system(size: 12.5))
                                        .foregroundColor(CinemaTheme.muted)
                                        .lineLimit(2)
                                }

                                HStack(spacing: 12) {
                                    Button {
                                        app.play(item: item)
                                    } label: {
                                        Label("立即播放", systemImage: "play.fill")
                                    }
                                    .buttonStyle(PrimaryAmberButtonStyle())

                                    Button {
                                        app.rematchTarget = item
                                    } label: {
                                        Label("编辑片名 / 手动识别", systemImage: "wand.and.stars")
                                    }
                                    .buttonStyle(GlassPillButtonStyle())

                                    Button {
                                        Task { await app.refreshItemMeta(item) }
                                    } label: {
                                        Label("刷新资料", systemImage: "arrow.clockwise")
                                    }
                                    .buttonStyle(GlassPillButtonStyle())
                                }
                                .padding(.top, 6)
                            }
                            Spacer()
                        }
                    }
                    .padding(.horizontal, 36)
                    .padding(.top, 82)
                    .padding(.bottom, 26)
                }

                // Files / Episodes Section
                VStack(alignment: .leading, spacing: 14) {
                    HStack(spacing: 12) {
                        Text(item.kind == "tv" ? "选集播放" : (item.hasMultipleProviders ? "多网盘片源版本" : "片源版本"))
                            .font(.system(size: 19, weight: .bold))
                            .foregroundColor(CinemaTheme.ivory)

                        if item.hasMultipleProviders {
                            ForEach([("all", item.kind == "tv" ? "自动最优" : "全部片源"), ("quark", "夸克网盘"), ("115", "115 网盘")], id: \.0) { code, lbl in
                                Button(lbl) {
                                    withAnimation(.easeOut(duration: 0.18)) {
                                        selectedProvider = code
                                        let nextSeasons = Set(item.displayFiles(providerFilter: code).map { $0.season ?? 1 }).sorted()
                                        if !nextSeasons.contains(selectedSeason), let firstS = nextSeasons.first {
                                            selectedSeason = firstS
                                        }
                                    }
                                }
                                .buttonStyle(GlassPillButtonStyle(active: selectedProvider == code, compact: true))
                            }
                        }

                        if item.kind == "tv" && seasons.count > 1 {
                            ForEach(seasons, id: \.self) { s in
                                Button("第 \(s) 季") {
                                    withAnimation(.easeOut(duration: 0.18)) { selectedSeason = s }
                                }
                                .buttonStyle(GlassPillButtonStyle(active: selectedSeason == s, compact: true))
                            }
                        }
                    }

                    let gridCols = [GridItem(.adaptive(minimum: item.kind == "tv" ? 210 : 320), spacing: 12)]
                    LazyVGrid(columns: gridCols, spacing: 12) {
                        ForEach(seasonFiles) { file in
                            episodeTile(file: file)
                        }
                    }
                }
                .padding(.horizontal, 36)
                .padding(.bottom, 56)
            }
        }
        .background(CinemaTheme.bg)
        .onAppear {
            if let first = seasons.first { selectedSeason = first }
        }
    }

    private func episodeTile(file: MediaFile) -> some View {
        let prog = app.progressMap[item.id]?.files[file.fid]
        let pct = (prog != nil && prog!.duration > 0) ? max(0, min(1, prog!.time / prog!.duration)) : 0
        let is115File = file.provider.lowercased() == "115"
        let isHovered = hoveredFileId == "\(file.provider):\(file.fid)"

        return Button {
            app.play(item: item, file: file)
        } label: {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 6) {
                    if item.hasMultipleProviders || is115File {
                        Text(is115File ? "115" : "夸克")
                            .font(.system(size: 9.5, weight: .bold))
                            .foregroundColor(is115File ? Color(hex: 0x93C5FD) : CinemaTheme.amber)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 2)
                            .background(is115File ? Color(hex: 0x6382F6).opacity(0.22) : CinemaTheme.amberSoft)
                            .clipShape(RoundedRectangle(cornerRadius: 4))
                    }
                    Text(file.episodeLabel)
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(isHovered ? CinemaTheme.amber : CinemaTheme.ivory)
                        .lineLimit(1)
                    Spacer()
                    if !file.quality.resolution.isEmpty {
                        Text(file.quality.resolution)
                            .font(.system(size: 10.5, weight: .bold))
                            .foregroundColor(CinemaTheme.amber)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(CinemaTheme.amberSoft)
                            .clipShape(RoundedRectangle(cornerRadius: 4))
                    }
                }

                Text("\(JsonHelper.formatBytes(file.size)) · \(file.ext.uppercased())")
                    .font(.system(size: 11.5))
                    .foregroundColor(CinemaTheme.muted)
                    .lineLimit(1)

                if pct > 0.01 {
                    GeometryReader { geo in
                        ZStack(alignment: .leading) {
                            Capsule().fill(Color.white.opacity(0.14))
                            Capsule().fill(CinemaTheme.amber).frame(width: geo.size.width * CGFloat(pct))
                        }
                    }
                    .frame(height: 3)
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(isHovered ? CinemaTheme.surfaceElevated : CinemaTheme.surface)
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(isHovered ? CinemaTheme.amber.opacity(0.75) : CinemaTheme.line, lineWidth: 1)
            )
            .offset(y: isHovered ? -3 : 0)
            .animation(.easeOut(duration: 0.16), value: isHovered)
        }
        .buttonStyle(.plain)
        .onHover { hovering in
            hoveredFileId = hovering ? "\(file.provider):\(file.fid)" : ""
        }
    }

    private func tagChip(_ text: String, amber: Bool = false) -> some View {
        Text(text)
            .font(.system(size: 11.5, weight: .semibold))
            .foregroundColor(amber ? CinemaTheme.amber : CinemaTheme.text)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(amber ? CinemaTheme.amberSoft : Color.white.opacity(0.1))
            .clipShape(Capsule())
    }
}
