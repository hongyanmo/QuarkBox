import SwiftUI
import AppKit

struct SettingsView: View {
    @EnvironmentObject var app: AppState
    @State private var confirmClear = false
    @State private var confirmLogout = false

    private var movieCount: Int { app.items.filter { $0.kind == "movie" }.count }
    private var tvCount: Int { app.items.filter { $0.kind == "tv" }.count }
    private var matchedCount: Int { app.items.filter { $0.meta != nil }.count }

    var body: some View {
        ScrollView(.vertical, showsIndicators: true) {
            VStack(alignment: .leading, spacing: 24) {
                Text("设置与片库管理")
                    .font(.system(size: 26, weight: .bold))
                    .foregroundColor(CinemaTheme.ivory)

                // Account & Cloud Storage Card
                sectionCard(title: "夸克网盘账号") {
                    HStack(spacing: 16) {
                        RemoteImageView(urlString: app.user?.avatar ?? "", placeholderIcon: "person.fill")
                            .frame(width: 54, height: 54)
                            .clipShape(Circle())
                            .overlay(Circle().stroke(CinemaTheme.amber.opacity(0.6), lineWidth: 1.5))

                        VStack(alignment: .leading, spacing: 4) {
                            HStack(spacing: 8) {
                                Text(app.user?.nickname ?? "夸克用户")
                                    .font(.system(size: 17, weight: .bold))
                                    .foregroundColor(CinemaTheme.ivory)
                                if let mt = app.member?.memberType, !mt.isEmpty {
                                    Text(mt.uppercased())
                                        .font(.system(size: 10.5, weight: .bold))
                                        .foregroundColor(Color(hex: 0x090A0F))
                                        .padding(.horizontal, 7)
                                        .padding(.vertical, 2)
                                        .background(CinemaTheme.amber)
                                        .clipShape(Capsule())
                                }
                            }
                            if let m = app.member, m.totalCapacity > 0 {
                                let pct = min(1.0, max(0.0, Double(m.useCapacity) / Double(m.totalCapacity)))
                                VStack(alignment: .leading, spacing: 5) {
                                    Text("网盘空间：\(JsonHelper.formatBytes(m.useCapacity)) / \(JsonHelper.formatBytes(m.totalCapacity))")
                                        .font(.system(size: 12.5))
                                        .foregroundColor(CinemaTheme.muted)
                                    GeometryReader { geo in
                                        ZStack(alignment: .leading) {
                                            Capsule().fill(Color.white.opacity(0.1))
                                            Capsule().fill(CinemaTheme.amber).frame(width: geo.size.width * CGFloat(pct))
                                        }
                                    }
                                    .frame(width: 280, height: 5)
                                }
                            }
                        }

                        Spacer()

                        Button {
                            confirmLogout = true
                        } label: {
                            Label("退出登录", systemImage: "rectangle.portrait.and.arrow.right")
                        }
                        .buttonStyle(GlassPillButtonStyle(compact: true))
                    }
                }

                // Scan Folders Card
                sectionCard(title: "网盘片库目录") {
                    VStack(alignment: .leading, spacing: 12) {
                        if app.scanRoots.isEmpty {
                            Text("尚未指定目录（默认扫描夸克网盘根目录「全部文件」）")
                                .font(.system(size: 13))
                                .foregroundColor(CinemaTheme.muted)
                        } else {
                            ForEach(app.scanRoots) { root in
                                HStack {
                                    Image(systemName: "folder.fill")
                                        .foregroundColor(CinemaTheme.amber)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(root.name)
                                            .font(.system(size: 13.5, weight: .semibold))
                                            .foregroundColor(CinemaTheme.ivory)
                                        if !root.path.isEmpty {
                                            Text(root.path)
                                                .font(.system(size: 11.5))
                                                .foregroundColor(CinemaTheme.muted2)
                                        }
                                    }
                                    Spacer()
                                    Button {
                                        app.removeScanRoot(fid: root.fid)
                                    } label: {
                                        Image(systemName: "trash")
                                            .foregroundColor(CinemaTheme.danger)
                                    }
                                    .buttonStyle(.plain)
                                }
                                .padding(10)
                                .background(CinemaTheme.bg.opacity(0.55))
                                .clipShape(RoundedRectangle(cornerRadius: 8))
                            }
                        }

                        HStack(spacing: 12) {
                            Button {
                                app.showFolderPicker = true
                            } label: {
                                Label("添加网盘目录", systemImage: "folder.badge.plus")
                            }
                            .buttonStyle(PrimaryAmberButtonStyle(compact: true))

                            if app.scanProgress.running {
                                Button {
                                    app.cancelScan()
                                } label: {
                                    Label("停止扫描", systemImage: "stop.circle")
                                }
                                .buttonStyle(GlassPillButtonStyle(compact: true))
                            } else {
                                Button {
                                    app.startScan()
                                } label: {
                                    Label("立即扫描片库", systemImage: "arrow.triangle.2.circlepath")
                                }
                                .buttonStyle(GlassPillButtonStyle(compact: true))
                            }
                        }
                    }
                }

                // Library & Metadata Card
                sectionCard(title: "片库统计与刮削") {
                    VStack(alignment: .leading, spacing: 14) {
                        HStack(spacing: 14) {
                            statBox(label: "总作品数", value: "\(app.items.count)")
                            statBox(label: "电影", value: "\(movieCount)")
                            statBox(label: "剧集", value: "\(tvCount)")
                            statBox(label: "已匹配海报", value: "\(matchedCount)")
                        }

                        Toggle(isOn: Binding(
                            get: { app.autoMatch },
                            set: { app.setAutoMatch($0) }
                        )) {
                            Text("扫描时自动匹配豆瓣 / WMDB 海报、评分与简介")
                                .font(.system(size: 13.5))
                                .foregroundColor(CinemaTheme.text)
                        }
                        .toggleStyle(.switch)

                        HStack(spacing: 12) {
                            Button {
                                app.enrichUnmatched()
                            } label: {
                                Label("补全未匹配海报", systemImage: "wand.and.stars")
                            }
                            .buttonStyle(GlassPillButtonStyle(compact: true))
                            .disabled(app.scanProgress.running)

                            Button {
                                NSWorkspace.shared.open(app.store.dataDir)
                            } label: {
                                Label("在 Finder 中打开数据目录", systemImage: "folder")
                            }
                            .buttonStyle(GlassPillButtonStyle(compact: true))

                            Spacer()

                            Button {
                                confirmClear = true
                            } label: {
                                Text("清空本地片库")
                                    .font(.system(size: 12.5, weight: .medium))
                                    .foregroundColor(CinemaTheme.danger)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                // Native Engine & Auto-Update Info Card
                sectionCard(title: "软件版本与更新") {
                    HStack(alignment: .center, spacing: 16) {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("QuarkBox v\(UpdateService.currentVersion) · Apple Silicon 原生架构（SwiftUI + AppKit + libmpv VideoToolbox）")
                                .font(.system(size: 13.5, weight: .semibold))
                                .foregroundColor(CinemaTheme.ivory)
                            Text("从 GitHub Releases 自动检查最新版本，确认后一键下载校验并更新，保留全部片库与登录数据。")
                                .font(.system(size: 12.5))
                                .foregroundColor(CinemaTheme.muted)
                            Text("数据目录：\(app.store.dataDir.path)")
                                .font(.system(size: 11.5))
                                .foregroundColor(CinemaTheme.muted2)
                        }
                        Spacer()
                        Button {
                            app.checkForUpdate()
                        } label: {
                            if app.checkingUpdate {
                                Label("检查中…", systemImage: "hourglass")
                            } else {
                                Label("检查更新", systemImage: "arrow.down.circle")
                            }
                        }
                        .buttonStyle(PrimaryAmberButtonStyle(compact: true))
                        .disabled(app.checkingUpdate)
                    }
                }
            }
            .padding(.horizontal, 36)
            .padding(.top, 84)
            .padding(.bottom, 56)
            .frame(maxWidth: 920, alignment: .leading)
        }
        .background(CinemaTheme.bg)
        .alert("确认清空本地片库？", isPresented: $confirmClear) {
            Button("取消", role: .cancel) {}
            Button("清空", role: .destructive) { app.clearLibrary() }
        } message: {
            Text("仅清空本地索引缓存，不会删除您夸克网盘中的任何视频文件。")
        }
        .alert("确认退出当前夸克账号？", isPresented: $confirmLogout) {
            Button("取消", role: .cancel) {}
            Button("退出登录", role: .destructive) { app.logout() }
        } message: {
            Text("退出后需要重新扫码或输入 Cookie 登录。")
        }
    }

    private func sectionCard<Content: View>(title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(title)
                .font(.system(size: 15, weight: .bold))
                .foregroundColor(CinemaTheme.amber)
            content()
        }
        .padding(20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(CinemaTheme.surface)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(CinemaTheme.line, lineWidth: 1)
        )
    }

    private func statBox(label: String, value: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(value)
                .font(.system(size: 22, weight: .bold, design: .rounded))
                .foregroundColor(CinemaTheme.ivory)
            Text(label)
                .font(.system(size: 12))
                .foregroundColor(CinemaTheme.muted)
        }
        .padding(.vertical, 12)
        .padding(.horizontal, 16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(CinemaTheme.bg.opacity(0.6))
        .clipShape(RoundedRectangle(cornerRadius: 10))
    }
}
