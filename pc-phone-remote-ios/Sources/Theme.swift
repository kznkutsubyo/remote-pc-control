import SwiftUI

enum Theme {
    static let bg = Color(uiColor: .systemBackground)
    static let surface1 = Color(uiColor: .secondarySystemBackground)
    static let surface2 = Color(uiColor: .tertiarySystemBackground)
    static let accent = Color(red: 0.427, green: 0.369, blue: 0.965) // #6D5EF6
    static let success = Color(uiColor: .systemGreen)
    static let warning = Color(uiColor: .systemOrange)
    static let danger = Color(uiColor: .systemRed)
}

struct KeyedItem<Value>: Identifiable {
    let id: String
    let value: Value
}

struct CoachMarkBanner: View {
    @EnvironmentObject var store: AppStore
    let key: String
    let message: String

    var body: some View {
        if !store.dismissedTips.contains(key) {
            HStack(alignment: .center, spacing: 10) {
                Image(systemName: "lightbulb.fill")
                    .foregroundColor(Theme.accent)
                    .accessibilityHidden(true)
                Text(message)
                    .font(.caption)
                    .foregroundStyle(.primary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Button {
                    withAnimation { store.dismissTip(key) }
                } label: {
                    Image(systemName: "xmark")
                        .frame(minWidth: 36, minHeight: 36)
                        .contentShape(Rectangle())
                }
                .foregroundStyle(.secondary)
                .accessibilityLabel("Dismiss tip")
            }
            .padding(12)
            .background(Theme.accent.opacity(0.14))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(Theme.accent.opacity(0.45), lineWidth: 1))
            .clipShape(RoundedRectangle(cornerRadius: 14))
        }
    }
}

struct StatusBadgePill: View {
    let text: String
    let tint: Color

    var body: some View {
        Text(text)
            .font(.caption.bold())
            .foregroundColor(tint)
            .padding(.horizontal, 10)
            .padding(.vertical, 5)
            .background(tint.opacity(0.15))
            .clipShape(Capsule())
    }
}

struct TelemetryCard: View {
    let title: String
    let value: String

    var body: some View {
        VStack(spacing: 4) {
            Text(value).font(.headline.bold()).foregroundStyle(.primary)
            Text(title).font(.caption).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 12)
        .background(Theme.surface1)
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }
}

struct ActionBtn: View {
    let title: String
    let icon: String
    let action: () -> Void

    init(_ title: String, _ icon: String, action: @escaping () -> Void) {
        self.title = title
        self.icon = icon
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            VStack(spacing: 6) {
                Image(systemName: icon).font(.title3)
                Text(title).font(.caption.bold()).lineLimit(1)
            }
            .foregroundStyle(.primary)
            .frame(maxWidth: .infinity, minHeight: 48)
            .padding(.vertical, 12)
            .background(Theme.surface2)
            .clipShape(RoundedRectangle(cornerRadius: 12))
        }
    }
}
