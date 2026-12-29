import SwiftUI
import UIKit

struct TransferTabView: View {
    @EnvironmentObject var store: AppStore
    let onPickFile: () -> Void

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 14) {
                CoachMarkBanner(
                    key: "transfer",
                    message: "Tip: Upload or download files from PC Downloads/PCPhoneRemote, edit the shared note, or sync the live Clipboard."
                )

                Button(action: onPickFile) {
                    Label("Send File from iPhone to PC (up to 2 GB)", systemImage: "square.and.arrow.up.fill")
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                }
                .buttonStyle(.borderedProminent)
                .tint(Theme.accent)
                .disabled(store.activeTransferName != nil)

                if let xferTitle = store.activeTransferName {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Text(xferTitle)
                                .font(.callout.bold())
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            Spacer()
                            Button("Cancel", role: .destructive) {
                                store.cancelActiveTransfer()
                            }
                            .font(.caption.bold())
                        }
                        if store.activeTransferProgress > 0 {
                            ProgressView(value: store.activeTransferProgress)
                                .tint(Theme.accent)
                        } else {
                            ProgressView()
                                .tint(Theme.accent)
                        }
                        if !store.activeTransferDetail.isEmpty {
                            Text(store.activeTransferDetail)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding()
                    .background(Theme.surface1)
                    .clipShape(RoundedRectangle(cornerRadius: 16))
                }

                Button {
                    store.openPcSharedFolder()
                } label: {
                    Label("Open Shared Folder on PC Screen", systemImage: "folder.fill")
                        .font(.subheadline.bold())
                        .frame(maxWidth: .infinity, minHeight: 44)
                }
                .buttonStyle(.bordered)
                .tint(.primary)

                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        Text("PC Shared Files").font(.subheadline.bold()).foregroundStyle(.secondary)
                        Spacer()
                        Button("Refresh") { Task { await store.refreshFiles() } }
                            .disabled(!store.canRefreshFiles)
                    }
                    switch store.sharedFilesState {
                    case .idle:
                        Text(store.activeProfile == nil ? "Select a PC in Settings." : "Tap Refresh to list files.")
                            .font(.caption).foregroundStyle(.secondary)
                    case .loading:
                        ProgressView("Loading files…").font(.caption)
                    case .failed(let reason):
                        Text("Couldn't load files. Tap Refresh to try again.")
                            .font(.caption.bold()).foregroundStyle(.primary)
                        Text(reason).font(.caption).foregroundStyle(.secondary)
                    case .loaded(let files) where files.isEmpty:
                        Text("No shared files yet.").font(.caption).foregroundStyle(.secondary)
                    case .loaded(let files):
                        ForEach(files) { file in
                            HStack(spacing: 10) {
                                Image(systemName: "doc.fill")
                                    .foregroundColor(Theme.accent)
                                    .accessibilityHidden(true)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(file.name).font(.callout.bold()).foregroundStyle(.primary).lineLimit(1)
                                    Text(ByteCountFormatter.string(fromByteCount: file.size, countStyle: .file))
                                        .font(.caption).foregroundStyle(.secondary)
                                }
                                Spacer()
                                if store.downloadingFileName == file.name {
                                    ProgressView()
                                        .frame(minWidth: 44, minHeight: 44)
                                } else {
                                    Button {
                                        store.downloadFile(name: file.name)
                                    } label: {
                                        Image(systemName: "square.and.arrow.down")
                                            .foregroundColor(Theme.accent)
                                            .frame(minWidth: 44, minHeight: 44)
                                            .contentShape(Rectangle())
                                    }
                                    .accessibilityLabel("Download \(file.name)")
                                }
                            }
                            .padding(.vertical, 4)
                        }
                    }
                }
                .padding()
                .background(Theme.surface1)
                .clipShape(RoundedRectangle(cornerRadius: 18))

                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        Text("Shared PC Note").font(.subheadline.bold()).foregroundStyle(.secondary)
                        Spacer()
                        Button("Copy") {
                            UIPasteboard.general.string = store.sharedNoteText
                        }
                        .font(.caption)
                    }
                    TextEditor(text: $store.sharedNoteText)
                        .frame(minHeight: 84)
                        .scrollContentBackground(.hidden)
                        .padding(8)
                        .background(Theme.surface2)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                    HStack {
                        Button("Reload Note") {
                            Task { await store.refreshNote() }
                        }
                        .buttonStyle(.bordered)
                        Spacer()
                        Button("Save Note") {
                            store.saveNote()
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(Theme.accent)
                    }
                }
                .padding()
                .background(Theme.surface1)
                .clipShape(RoundedRectangle(cornerRadius: 18))

                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        Text("Live PC Clipboard").font(.subheadline.bold()).foregroundStyle(.secondary)
                        Spacer()
                        Button("Paste iPhone") {
                            store.clipboardText = UIPasteboard.general.string ?? store.clipboardText
                        }
                        .font(.caption)
                    }
                    TextEditor(text: $store.clipboardText)
                        .frame(minHeight: 90)
                        .scrollContentBackground(.hidden)
                        .padding(8)
                        .background(Theme.surface2)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                    HStack {
                        Button("Pull from PC") {
                            Task {
                                guard let p = store.activeProfile else { return }
                                if let res = try? await store.callAction(profile: p, payload: ["action": "clipboard.get"]) {
                                    let val = (res["text"] as? String) ?? ""
                                    store.clipboardText = val
                                    UIPasteboard.general.string = val
                                }
                            }
                        }
                        .buttonStyle(.bordered)
                        Spacer()
                        Button("Push to PC") {
                            store.performCommand(["action": "clipboard.set", "text": store.clipboardText], successNote: "PC Clipboard updated")
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(Theme.accent)
                    }
                }
                .padding()
                .background(Theme.surface1)
                .clipShape(RoundedRectangle(cornerRadius: 18))
            }
            .padding()
        }
        .background(Theme.bg)
        .task(id: store.activeProfile?.id) {
            await store.refreshFiles()
            await store.refreshNote()
        }
        .sheet(item: $store.downloadedFileItem) { item in
            ActivityShareSheet(items: [item.url])
        }
    }
}

struct ActivityShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
