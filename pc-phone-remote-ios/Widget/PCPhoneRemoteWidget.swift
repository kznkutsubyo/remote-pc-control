import SwiftUI
import WidgetKit

private struct QuickWidgetEntry: TimelineEntry {
    let date: Date
}

private struct QuickWidgetProvider: TimelineProvider {
    func placeholder(in context: Context) -> QuickWidgetEntry {
        QuickWidgetEntry(date: Date())
    }

    func getSnapshot(in context: Context, completion: @escaping (QuickWidgetEntry) -> Void) {
        completion(QuickWidgetEntry(date: Date()))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<QuickWidgetEntry>) -> Void) {
        let entry = QuickWidgetEntry(date: Date())
        completion(Timeline(entries: [entry], policy: .never))
    }
}

private enum WidgetPalette {
    static let bg = Color(red: 0.031, green: 0.035, blue: 0.051)       // #08090D
    static let surface = Color(red: 0.071, green: 0.078, blue: 0.125)  // #121420
    static let border = Color(red: 0.137, green: 0.153, blue: 0.231)   // #23273B
    static let accent = Color(red: 0.427, green: 0.369, blue: 0.965)   // #6D5EF6
    static let mint = Color(red: 0.369, green: 0.918, blue: 0.831)     // #5EEAD4
    static let text = Color(red: 0.957, green: 0.965, blue: 0.988)     // #F4F6FC
}

private struct QuickActionLink: View {
    let title: String
    let symbol: String
    let op: String
    let tint: Color

    var body: some View {
        Link(destination: URL(string: "pcphone://quick?op=\(op)")!) {
            VStack(spacing: 4) {
                Image(systemName: symbol)
                    .font(.subheadline.bold())
                    .foregroundColor(tint)
                Text(title)
                    .font(.caption2.bold())
                    .foregroundColor(WidgetPalette.text)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .padding(.vertical, 6)
            .background(WidgetPalette.surface)
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(WidgetPalette.border, lineWidth: 1))
            .clipShape(RoundedRectangle(cornerRadius: 10))
        }
    }
}

private struct QuickWidgetView: View {
    @Environment(\.widgetFamily) var family
    let entry: QuickWidgetEntry

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Image(systemName: "desktopcomputer")
                    .font(.caption.bold())
                    .foregroundColor(WidgetPalette.accent)
                Text("PC Remote")
                    .font(.caption.bold())
                    .foregroundColor(WidgetPalette.text)
                Spacer()
                if family == .systemMedium {
                    Link(destination: URL(string: "pcphone://quick?op=wake")!) {
                        Label("Wake", systemImage: "bolt.fill")
                            .font(.caption2.bold())
                            .foregroundColor(WidgetPalette.mint)
                    }
                }
            }

            if family == .systemSmall {
                HStack(spacing: 6) {
                    QuickActionLink(title: "Lock", symbol: "lock.fill", op: "lock", tint: WidgetPalette.accent)
                    QuickActionLink(title: "Play", symbol: "playpause.fill", op: "play_pause", tint: WidgetPalette.mint)
                }
                HStack(spacing: 6) {
                    QuickActionLink(title: "Mute", symbol: "speaker.slash.fill", op: "mute", tint: WidgetPalette.text)
                    QuickActionLink(title: "Off", symbol: "display", op: "screen_off", tint: WidgetPalette.accent)
                }
            } else {
                HStack(spacing: 8) {
                    QuickActionLink(title: "Lock", symbol: "lock.fill", op: "lock", tint: WidgetPalette.accent)
                    QuickActionLink(title: "Play", symbol: "playpause.fill", op: "play_pause", tint: WidgetPalette.mint)
                    QuickActionLink(title: "Mute", symbol: "speaker.slash.fill", op: "mute", tint: WidgetPalette.text)
                    QuickActionLink(title: "Screen Off", symbol: "display", op: "screen_off", tint: WidgetPalette.accent)
                }
            }
        }
        .padding(12)
        .widgetCardBackground()
    }
}

private extension View {
    @ViewBuilder
    func widgetCardBackground() -> some View {
        if #available(iOSApplicationExtension 17.0, *) {
            self.containerBackground(WidgetPalette.bg, for: .widget)
        } else {
            self.background(WidgetPalette.bg)
        }
    }
}

@main
struct PCPhoneRemoteWidget: Widget {
    let kind: String = "PCPhoneRemoteWidget"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: QuickWidgetProvider()) { entry in
            QuickWidgetView(entry: entry)
        }
        .configurationDisplayName("PC Remote Controls")
        .description("Quickly lock, mute, play/pause, wake, or turn off your PC screen.")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}
