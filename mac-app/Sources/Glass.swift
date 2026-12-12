import SwiftUI

extension Color {
    static let dcBack = Color(red: 0.055, green: 0.106, blue: 0.122)
    static let dcAccent = Color(red: 0.498, green: 0.827, blue: 0.878)
    static let dcGood = Color(red: 0.373, green: 0.827, blue: 0.643)
}

// Real Liquid Glass needs the macOS 26 SDK to build and macOS 26 to run.
// Anything older gets frosted material, so the app still builds and works.
extension View {
    @ViewBuilder
    func liquidGlass(_ radius: CGFloat = 24, tint: Color? = nil) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        #if compiler(>=6.2)
        if #available(macOS 26.0, *) {
            self.glassEffect(tint.map { Glass.regular.tint($0) } ?? Glass.regular, in: shape)
        } else {
            self.frosted(shape, tint: tint)
        }
        #else
        self.frosted(shape, tint: tint)
        #endif
    }

    private func frosted(_ shape: RoundedRectangle, tint: Color?) -> some View {
        self
            .background(tint ?? .clear, in: shape)
            .background(.ultraThinMaterial, in: shape)
            .overlay(shape.strokeBorder(
                LinearGradient(colors: [.white.opacity(0.35), .white.opacity(0.05)],
                               startPoint: .top, endPoint: .bottom), lineWidth: 1))
    }

    @ViewBuilder
    func glassButton(prominent: Bool = false) -> some View {
        #if compiler(>=6.2)
        if #available(macOS 26.0, *) {
            if prominent {
                self.buttonStyle(.glassProminent)
            } else {
                self.buttonStyle(.glass)
            }
        } else {
            self.plainButton(prominent: prominent)
        }
        #else
        self.plainButton(prominent: prominent)
        #endif
    }

    @ViewBuilder
    private func plainButton(prominent: Bool) -> some View {
        if prominent {
            self.buttonStyle(.borderedProminent)
        } else {
            self.buttonStyle(.bordered)
        }
    }
}

/// Soft colored light drifting behind the glass, so there is something for it to bend.
struct Backdrop: View {
    @State private var drift = false
    @Environment(\.accessibilityReduceMotion) private var still

    var body: some View {
        ZStack {
            Color.dcBack
            blob(.dcAccent, 340).offset(x: drift ? -150 : -90, y: drift ? -230 : -170)
            blob(Color(red: 0.36, green: 0.42, blue: 0.95), 380).offset(x: drift ? 170 : 110, y: drift ? 40 : -40)
            blob(.dcGood, 300).offset(x: drift ? -60 : -140, y: drift ? 260 : 320)
        }
        .ignoresSafeArea()
        .onAppear {
            guard !still else { return }
            withAnimation(.easeInOut(duration: 14).repeatForever(autoreverses: true)) { drift = true }
        }
    }

    private func blob(_ color: Color, _ size: CGFloat) -> some View {
        Circle().fill(color.opacity(0.38)).frame(width: size, height: size).blur(radius: 90)
    }
}

/// A rounded glass panel holding a group of controls.
struct Card<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 10) { content }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .liquidGlass(24)
    }
}
