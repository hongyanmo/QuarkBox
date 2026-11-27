import SwiftUI
import AppKit
import CoreImage
import CoreImage.CIFilterBuiltins

public enum CinemaTheme {
    // Obsidian Cinema palette — matching Windows Native 2.0
    public static let bg = Color(hex: 0x090A0F)
    public static let surface = Color(hex: 0x131622)
    public static let surfaceElevated = Color(hex: 0x1B2032)
    public static let surfaceHover = Color(hex: 0x232940)
    public static let line = Color.white.opacity(0.09)
    public static let lineStrong = Color.white.opacity(0.18)

    public static let amber = Color(hex: 0xF5B547)
    public static let amberSoft = Color(hex: 0xF5B547).opacity(0.16)
    public static let amberGlow = Color(hex: 0xE59A24)
    public static let ivory = Color(hex: 0xFFFFFF)
    public static let text = Color(hex: 0xF2F4F8)
    public static let muted = Color(hex: 0x9AA3B8)
    public static let muted2 = Color(hex: 0x6B7388)
    public static let danger = Color(hex: 0xF05D5E)
    public static let success = Color(hex: 0x3ECF8E)

    public static let nsBg = NSColor(srgbRed: 9/255, green: 10/255, blue: 15/255, alpha: 1)

    public static func generateQRCode(from text: String) -> NSImage? {
        let context = CIContext()
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 10, y: 10))
        guard let cgImage = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        return NSImage(cgImage: cgImage, size: NSSize(width: scaled.extent.width, height: scaled.extent.height))
    }
}

extension Color {
    init(hex: UInt32, opacity: Double = 1.0) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: opacity)
    }
}

struct BrandMarkView: View {
    var size: CGFloat = 28

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: size * 0.28, style: .continuous)
                .fill(
                    LinearGradient(
                        colors: [CinemaTheme.amber, CinemaTheme.amberGlow],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
            Image(systemName: "play.fill")
                .font(.system(size: size * 0.44, weight: .bold))
                .foregroundColor(Color(hex: 0x090A0F))
                .offset(x: size * 0.04)
        }
        .frame(width: size, height: size)
        .shadow(color: CinemaTheme.amber.opacity(0.32), radius: 8, y: 2)
    }
}

struct PrimaryAmberButtonStyle: ButtonStyle {
    var compact: Bool = false

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: compact ? 13 : 14, weight: .semibold))
            .foregroundColor(Color(hex: 0x090A0F))
            .padding(.horizontal, compact ? 14 : 20)
            .padding(.vertical, compact ? 7 : 10)
            .background(
                Capsule()
                    .fill(configuration.isPressed ? CinemaTheme.amberGlow : CinemaTheme.amber)
            )
            .scaleEffect(configuration.isPressed ? 0.98 : 1.0)
            .animation(.easeOut(duration: 0.12), value: configuration.isPressed)
    }
}

struct GlassPillButtonStyle: ButtonStyle {
    var active: Bool = false
    var compact: Bool = false

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: compact ? 12.5 : 13.5, weight: .medium))
            .foregroundColor(active ? CinemaTheme.amber : CinemaTheme.text)
            .padding(.horizontal, compact ? 12 : 16)
            .padding(.vertical, compact ? 6 : 9)
            .background(
                Capsule()
                    .fill(active ? CinemaTheme.amberSoft : Color.white.opacity(configuration.isPressed ? 0.16 : 0.09))
            )
            .overlay(
                Capsule()
                    .stroke(active ? CinemaTheme.amber.opacity(0.65) : CinemaTheme.lineStrong, lineWidth: 1)
            )
            .scaleEffect(configuration.isPressed ? 0.98 : 1.0)
            .animation(.easeOut(duration: 0.12), value: configuration.isPressed)
    }
}
