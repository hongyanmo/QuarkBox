import Foundation
import AppKit
import CryptoKit

public struct AppUpdateInfo: Identifiable, Equatable {
    public var id: String { tagName + ":" + latestVersion }
    public let currentVersion: String
    public let latestVersion: String
    public let tagName: String
    public let releaseName: String
    public let releaseNotes: String
    public let htmlUrl: String
    public let assetName: String
    public let assetUrl: String
    public let assetSize: Int64
    public let sha256Url: String
    public let hasUpdate: Bool
}

public struct UpdateDownloadProgress: Sendable {
    public let stage: String
    public let bytesReceived: Int64
    public let totalBytes: Int64
    public let fraction: Double
}

public enum UpdateError: LocalizedError {
    case message(String)
    public var errorDescription: String? {
        switch self { case .message(let m): return m }
    }
}

public enum UpdateService {
    public static let fallbackVersion = "2.0.0"
    public static let repoUrl = "https://github.com/hongyanmo/QuarkBox"
    private static let latestApiUrl = "https://api.github.com/repos/hongyanmo/QuarkBox/releases/latest"
    private static let listApiUrl = "https://api.github.com/repos/hongyanmo/QuarkBox/releases?per_page=1"

    public static var currentVersion: String {
        if let v = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String, !v.isEmpty {
            return v
        }
        return fallbackVersion
    }

    private static func makeRequest(url: URL, timeout: TimeInterval = 20) -> URLRequest {
        var req = URLRequest(url: url, timeoutInterval: timeout)
        req.setValue("QuarkBox-macOS/\(currentVersion)", forHTTPHeaderField: "User-Agent")
        req.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        req.setValue("2022-11-28", forHTTPHeaderField: "X-GitHub-Api-Version")
        return req
    }

    public static func checkForUpdate() async throws -> AppUpdateInfo {
        guard let latestURL = URL(string: latestApiUrl), let listURL = URL(string: listApiUrl) else {
            throw UpdateError.message("更新地址无效")
        }

        let (data, resp) = try await URLSession.shared.data(for: makeRequest(url: latestURL))
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0

        let dict: [String: Any]
        if (200..<300).contains(status) {
            guard let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                throw UpdateError.message("无法解析 GitHub Release 响应")
            }
            dict = obj
        } else if status == 404 {
            let (listData, listResp) = try await URLSession.shared.data(for: makeRequest(url: listURL))
            let listStatus = (listResp as? HTTPURLResponse)?.statusCode ?? 0
            guard (200..<300).contains(listStatus) else {
                throw UpdateError.message("GitHub 接口返回 HTTP \(listStatus)")
            }
            guard let arr = try JSONSerialization.jsonObject(with: listData) as? [[String: Any]], let first = arr.first else {
                throw UpdateError.message("仓库暂未发布任何 Release 版本")
            }
            dict = first
        } else {
            throw UpdateError.message("GitHub 接口返回 HTTP \(status)")
        }

        return parseRelease(dict)
    }

    public static func parseRelease(_ dict: [String: Any]) -> AppUpdateInfo {
        let cur = currentVersion
        let tagName = (dict["tag_name"] as? String) ?? ""
        let releaseName = ((dict["name"] as? String) ?? "").isEmpty ? tagName : ((dict["name"] as? String) ?? tagName)
        let releaseNotes = (dict["body"] as? String) ?? ""
        let rawHtml = (dict["html_url"] as? String) ?? ""
        let htmlUrl = rawHtml.isEmpty ? "\(repoUrl)/releases" : rawHtml

        var dmgAsset: [String: Any]?
        var macZipAsset: [String: Any]?
        var sha256Url = ""

        if let assets = dict["assets"] as? [[String: Any]] {
            for a in assets {
                let name = (a["name"] as? String) ?? ""
                let lower = name.lowercased()
                let url = (a["browser_download_url"] as? String) ?? ""
                if url.isEmpty { continue }

                if lower == "sha256sums.txt" || lower.contains("sha256") {
                    sha256Url = url
                } else if lower.hasSuffix(".dmg") && (lower.contains("mac") || lower.contains("arm64") || dmgAsset == nil) {
                    dmgAsset = a
                } else if lower.hasSuffix(".zip") && (lower.contains("mac") || lower.contains("darwin")) {
                    macZipAsset = a
                }
            }
        }

        let chosen = dmgAsset ?? macZipAsset
        let assetName = (chosen?["name"] as? String) ?? ""
        let assetUrl = (chosen?["browser_download_url"] as? String) ?? ""
        let assetSize = (chosen?["size"] as? NSNumber)?.int64Value ?? 0

        let fromAsset = extractVersion(assetName)
        let fromTag = extractVersion(tagName)
        let latest = !fromAsset.isEmpty ? fromAsset : (!fromTag.isEmpty ? fromTag : tagName.trimmingCharacters(in: CharacterSet(charactersIn: "vV")))
        let hasUpdate = !latest.isEmpty && compareVersions(latest, cur) > 0

        return AppUpdateInfo(
            currentVersion: cur,
            latestVersion: latest,
            tagName: tagName,
            releaseName: releaseName,
            releaseNotes: releaseNotes,
            htmlUrl: htmlUrl,
            assetName: assetName,
            assetUrl: assetUrl,
            assetSize: assetSize,
            sha256Url: sha256Url,
            hasUpdate: hasUpdate
        )
    }

    public static func extractVersion(_ text: String) -> String {
        guard !text.isEmpty,
              let regex = try? NSRegularExpression(pattern: "v?(\\d+\\.\\d+(?:\\.\\d+)?)", options: [.caseInsensitive])
        else { return "" }
        let ns = text as NSString
        let matches = regex.matches(in: text, range: NSRange(location: 0, length: ns.length))
        guard let last = matches.last, last.numberOfRanges >= 2 else { return "" }
        return ns.substring(with: last.range(at: 1))
    }

    public static func compareVersions(_ a: String, _ b: String) -> Int {
        let pa = parseParts(a)
        let pb = parseParts(b)
        let n = max(pa.count, pb.count)
        for i in 0..<n {
            let va = i < pa.count ? pa[i] : 0
            let vb = i < pb.count ? pb[i] : 0
            if va != vb { return va < vb ? -1 : 1 }
        }
        return 0
    }

    private static func parseParts(_ v: String) -> [Int] {
        var clean = v.trimmingCharacters(in: .whitespacesAndNewlines)
        if clean.hasPrefix("v") || clean.hasPrefix("V") { clean.removeFirst() }
        if let dash = clean.firstIndex(of: "-") { clean = String(clean[..<dash]) }
        if clean.isEmpty { return [0] }
        return clean.split(separator: ".").map { Int($0) ?? 0 }
    }

    /// Downloads, verifies SHA-256, and applies the update.
    /// Returns true if the app should terminate immediately so the detached installer can swap & relaunch QuarkBox.app.
    public static func downloadAndApply(
        _ info: AppUpdateInfo,
        onProgress: @escaping @Sendable (UpdateDownloadProgress) -> Void
    ) async throws -> Bool {
        guard !info.assetUrl.isEmpty, let url = URL(string: info.assetUrl) else {
            throw UpdateError.message("当前 Release 未附带 macOS 更新包，请前往发布页查看。")
        }

        let fm = FileManager.default
        let cacheBase = fm.urls(for: .cachesDirectory, in: .userDomainMask).first ?? URL(fileURLWithPath: NSTemporaryDirectory())
        let workDir = cacheBase.appendingPathComponent("QuarkBox/Update-\(Int(Date().timeIntervalSince1970))", isDirectory: true)
        try fm.createDirectory(at: workDir, withIntermediateDirectories: true)

        let downloadPath = workDir.appendingPathComponent(info.assetName.isEmpty ? "update.zip" : info.assetName)
        onProgress(UpdateDownloadProgress(stage: "正在连接 GitHub 下载更新包…", bytesReceived: 0, totalBytes: info.assetSize, fraction: 0))

        let (bytes, resp) = try await URLSession.shared.bytes(for: makeRequest(url: url, timeout: 300))
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else {
            throw UpdateError.message("下载更新包失败（HTTP \(status)）")
        }

        let total = resp.expectedContentLength > 0 ? resp.expectedContentLength : info.assetSize
        fm.createFile(atPath: downloadPath.path, contents: nil)
        let fh = try FileHandle(forWritingTo: downloadPath)
        var buffer = Data()
        buffer.reserveCapacity(65536)
        var received: Int64 = 0
        var lastEmit = Date.distantPast

        do {
            for try await b in bytes {
                if Task.isCancelled {
                    try? fh.close()
                    throw CancellationError()
                }
                buffer.append(b)
                if buffer.count >= 65536 {
                    try fh.write(contentsOf: buffer)
                    received += Int64(buffer.count)
                    buffer.removeAll(keepingCapacity: true)
                    let now = Date()
                    if now.timeIntervalSince(lastEmit) > 0.12 {
                        lastEmit = now
                        let frac = total > 0 ? min(1.0, Double(received) / Double(total)) : 0
                        onProgress(UpdateDownloadProgress(stage: "正在下载 \(info.assetName)", bytesReceived: received, totalBytes: total, fraction: frac))
                    }
                }
            }
            if !buffer.isEmpty {
                try fh.write(contentsOf: buffer)
                received += Int64(buffer.count)
                buffer.removeAll()
            }
            try fh.close()
        } catch {
            try? fh.close()
            throw error
        }

        // Optional SHA-256 integrity verification
        if !info.sha256Url.isEmpty, let shaURL = URL(string: info.sha256Url) {
            onProgress(UpdateDownloadProgress(stage: "正在校验 SHA-256 完整性…", bytesReceived: received, totalBytes: max(total, received), fraction: 1.0))
            if let (shaData, shaResp) = try? await URLSession.shared.data(for: makeRequest(url: shaURL, timeout: 15)),
               ((shaResp as? HTTPURLResponse)?.statusCode ?? 0) == 200,
               let sumsText = String(data: shaData, encoding: .utf8) {
                let expected = findExpectedSha256(sumsText: sumsText, assetName: info.assetName)
                if !expected.isEmpty {
                    let actual = try computeSha256(fileURL: downloadPath)
                    if actual.lowercased() != expected.lowercased() {
                        throw UpdateError.message("SHA-256 校验不匹配，更新包可能下载不完整，请重试。")
                    }
                }
            }
        }

        let lower = downloadPath.lastPathComponent.lowercased()
        if lower.hasSuffix(".dmg") {
            onProgress(UpdateDownloadProgress(stage: "正在挂载安装包并准备自动升级…", bytesReceived: received, totalBytes: max(total, received), fraction: 1.0))
            return try applyDmgUpdate(dmgPath: downloadPath, workDir: workDir)
        } else if lower.hasSuffix(".zip") {
            onProgress(UpdateDownloadProgress(stage: "正在解压并编译新版本 QuarkBox.app（约 15 秒）…", bytesReceived: received, totalBytes: max(total, received), fraction: 1.0))
            return try await applySourceZipUpdate(zipPath: downloadPath, workDir: workDir)
        } else {
            NSWorkspace.shared.activateFileViewerSelecting([downloadPath])
            return false
        }
    }

    private static func applyDmgUpdate(dmgPath: URL, workDir: URL) throws -> Bool {
        let mountDir = workDir.appendingPathComponent("mnt", isDirectory: true)
        try FileManager.default.createDirectory(at: mountDir, withIntermediateDirectories: true)
        let attachStatus = runSync("/usr/bin/hdiutil", ["attach", dmgPath.path, "-nobrowse", "-quiet", "-mountpoint", mountDir.path])
        guard attachStatus == 0 else {
            NSWorkspace.shared.open(dmgPath)
            return false
        }

        let newApp = mountDir.appendingPathComponent("QuarkBox.app")
        guard FileManager.default.fileExists(atPath: newApp.path) else {
            _ = runSync("/usr/bin/hdiutil", ["detach", mountDir.path, "-quiet"])
            NSWorkspace.shared.open(dmgPath)
            return false
        }

        return try scheduleAppReplacementOrOpen(newApp: newApp, workDir: workDir, detachMount: mountDir)
    }

    private static func applySourceZipUpdate(zipPath: URL, workDir: URL) async throws -> Bool {
        let extractDir = workDir.appendingPathComponent("src", isDirectory: true)
        try FileManager.default.createDirectory(at: extractDir, withIntermediateDirectories: true)

        let unzipCode = await Task.detached {
            runSync("/usr/bin/unzip", ["-qo", zipPath.path, "-d", extractDir.path])
        }.value
        guard unzipCode == 0 else {
            throw UpdateError.message("解压 macOS 更新包失败")
        }

        guard let buildScript = findBuildScript(in: extractDir) else {
            NSWorkspace.shared.activateFileViewerSelecting([extractDir])
            throw UpdateError.message("更新包中未找到 build-macos.sh，已为您打开解压目录")
        }

        let buildDir = buildScript.deletingLastPathComponent()
        let buildCode = await Task.detached {
            _ = runSync("/bin/chmod", ["+x", buildScript.path])
            return runSync("/bin/bash", [buildScript.path], cwd: buildDir)
        }.value

        let builtApp = buildDir.appendingPathComponent("dist/QuarkBox.app")
        guard buildCode == 0 && FileManager.default.fileExists(atPath: builtApp.path) else {
            NSWorkspace.shared.activateFileViewerSelecting([buildDir])
            throw UpdateError.message("自动编译新版失败（请确认已安装 Xcode Command Line Tools 与 Homebrew mpv），已为您打开源码目录")
        }

        return try scheduleAppReplacementOrOpen(newApp: builtApp, workDir: workDir, detachMount: nil)
    }

    private static func scheduleAppReplacementOrOpen(newApp: URL, workDir: URL, detachMount: URL?) throws -> Bool {
        let bundleURL = Bundle.main.bundleURL
        let isAppBundle = bundleURL.pathExtension.lowercased() == "app"
        let parentDir = bundleURL.deletingLastPathComponent()
        let canReplaceInPlace = isAppBundle && FileManager.default.isWritableFile(atPath: parentDir.path)

        if !canReplaceInPlace {
            if let mp = detachMount {
                // Copy out of DMG before detaching so it stays usable
                let copied = workDir.appendingPathComponent("QuarkBox.app")
                _ = runSync("/usr/bin/ditto", [newApp.path, copied.path])
                _ = runSync("/usr/bin/hdiutil", ["detach", mp.path, "-quiet"])
                NSWorkspace.shared.open(copied)
                NSWorkspace.shared.activateFileViewerSelecting([copied])
            } else {
                NSWorkspace.shared.open(newApp)
                NSWorkspace.shared.activateFileViewerSelecting([newApp])
            }
            return false
        }

        let scriptURL = workDir.appendingPathComponent("apply-update.sh")
        let pid = ProcessInfo.processInfo.processIdentifier
        let detachCmd = detachMount != nil ? "/usr/bin/hdiutil detach \(shellQuote(detachMount!.path)) -quiet || true" : ":"
        let script = """
        #!/bin/bash
        for i in $(seq 1 60); do
          if ! kill -0 \(pid) 2>/dev/null; then break; fi
          sleep 0.25
        done
        sleep 0.3
        /bin/rm -rf \(shellQuote(bundleURL.path))
        /usr/bin/ditto \(shellQuote(newApp.path)) \(shellQuote(bundleURL.path))
        \(detachCmd)
        /usr/bin/open -n \(shellQuote(bundleURL.path))
        sleep 2
        /bin/rm -rf \(shellQuote(workDir.path))
        """
        try script.write(to: scriptURL, atomically: true, encoding: .utf8)
        _ = runSync("/bin/chmod", ["+x", scriptURL.path])

        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/bin/bash")
        p.arguments = [scriptURL.path]
        try p.run()
        return true
    }

    private static func findBuildScript(in dir: URL) -> URL? {
        let direct = dir.appendingPathComponent("build-macos.sh")
        if FileManager.default.fileExists(atPath: direct.path) { return direct }
        if let subs = try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) {
            for s in subs {
                let cand = s.appendingPathComponent("build-macos.sh")
                if FileManager.default.fileExists(atPath: cand.path) { return cand }
            }
        }
        return nil
    }

    private static func runSync(_ exe: String, _ args: [String], cwd: URL? = nil) -> Int32 {
        let p = Process()
        p.executableURL = URL(fileURLWithPath: exe)
        p.arguments = args
        if let cwd = cwd { p.currentDirectoryURL = cwd }
        var env = ProcessInfo.processInfo.environment
        let basePath = "/opt/homebrew/bin:/opt/homebrew/sbin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin"
        env["PATH"] = basePath + ":" + (env["PATH"] ?? "")
        p.environment = env
        do {
            try p.run()
            p.waitUntilExit()
            return p.terminationStatus
        } catch {
            return -1
        }
    }

    private static func shellQuote(_ s: String) -> String {
        return "'" + s.replacingOccurrences(of: "'", with: "'\\''") + "'"
    }

    private static func findExpectedSha256(sumsText: String, assetName: String) -> String {
        guard !sumsText.isEmpty && !assetName.isEmpty else { return "" }
        for line in sumsText.components(separatedBy: .newlines) {
            let trimmed = line.trimmingCharacters(in: .whitespacesAndNewlines)
            let parts = trimmed.split(maxSplits: 1, whereSeparator: { $0 == " " || $0 == "\t" })
            guard parts.count == 2 else { continue }
            let hash = String(parts[0])
            guard hash.count == 64 else { continue }
            let fname = String(parts[1]).trimmingCharacters(in: CharacterSet(charactersIn: " \t*"))
            let base = URL(fileURLWithPath: fname).lastPathComponent
            if base.caseInsensitiveCompare(assetName) == .orderedSame {
                return hash.lowercased()
            }
        }
        return ""
    }

    private static func computeSha256(fileURL: URL) throws -> String {
        let fh = try FileHandle(forReadingFrom: fileURL)
        defer { try? fh.close() }
        var hasher = SHA256()
        while autoreleasepool(invoking: {
            let chunk = fh.readData(ofLength: 65536)
            if chunk.isEmpty { return false }
            hasher.update(data: chunk)
            return true
        }) {}
        let digest = hasher.finalize()
        return digest.map { String(format: "%02x", $0) }.joined()
    }
}
