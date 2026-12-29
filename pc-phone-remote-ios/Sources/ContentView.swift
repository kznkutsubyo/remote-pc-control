import SwiftUI
import UniformTypeIdentifiers

struct ContentView: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @State private var showScannerSheet = false
    @State private var showQrCameraSheet = false
    @State private var showEditorSheet = false
    @State private var editingProfile: DeviceProfile?
    @State private var showUnlockSheet = false
    @State private var showFileImporter = false
    @State private var showScreenSheet = false
    @State private var showAudioSheet = false

    var body: some View {
        VStack(spacing: 0) {
            TopHeaderBar(
                onOpenQrCamera: { showQrCameraSheet = true },
                onOpenScanner: {
                    store.scanLAN()
                    showScannerSheet = true
                }
            )

            HStack(spacing: 0) {
                TabView(selection: $store.currentTab) {
                RemoteTabView(
                    onOpenUnlock: { showUnlockSheet = true },
                    onOpenAudio: {
                        Task { await store.refreshAudio() }
                        showAudioSheet = true
                    }
                )
                .tag(0)
                .tabItem { Label("Remote", systemImage: "tv.and.mediabox") }

                StudioProTabView(onOpenScreen: { showScreenSheet = true })
                    .tag(1)
                    .tabItem { Label("Studio Pro", systemImage: "slider.horizontal.3") }

                TransferTabView(onPickFile: { showFileImporter = true })
                    .tag(2)
                    .tabItem { Label("Files", systemImage: "folder.badge.plus") }

                SettingsTabView(
                    onOpenQrCamera: { showQrCameraSheet = true },
                    onOpenScanner: {
                        store.scanLAN()
                        showScannerSheet = true
                    },
                    onAddManual: {
                        editingProfile = nil
                        showEditorSheet = true
                    },
                    onEdit: { profile in
                        editingProfile = profile
                        showEditorSheet = true
                    }
                )
                .tag(3)
                .tabItem { Label("Devices", systemImage: "desktopcomputer") }
                }
                .tint(Theme.accent)

                if horizontalSizeClass == .regular && store.activeProfile != nil {
                    Divider()
                    ScreenLivePaneView(isEmbedded: true)
                        .frame(maxWidth: 480)
                }
            }
        }
        .background(Theme.bg)
        .sheet(isPresented: $store.showOnboardingTour) {
            OnboardingTourSheet { store.completeTour() }
        }
        .sheet(isPresented: $showQrCameraSheet) {
            QRScannerView { rawCode in
                if let url = URL(string: rawCode.trimmingCharacters(in: .whitespacesAndNewlines)) {
                    store.handleIncomingURL(url)
                }
            }
        }
        .sheet(isPresented: $showScreenSheet) {
            ScreenLiveSheet()
        }
        .sheet(isPresented: $showAudioSheet) {
            AudioMixerSheet()
        }
        .sheet(isPresented: $showScannerSheet) {
            LanScannerSheet(onSelect: { pc in
                editingProfile = DeviceProfile(
                    name: pc.name,
                    host: pc.https ? "https://\(pc.host):\(pc.port)" : pc.host,
                    port: String(pc.port),
                    pin: "",
                    mac: pc.mac,
                    tlsFingerprint: pc.tlsFingerprint
                )
                showScannerSheet = false
                showEditorSheet = true
            })
        }
        .sheet(isPresented: $showEditorSheet) {
            DeviceEditorSheet(initial: editingProfile) { saved in
                store.addOrUpdateProfile(saved)
                store.currentTab = 0
                Task {
                    await store.refreshStatus()
                    await store.refreshBrightness()
                    await store.refreshCustomButtons()
                }
            }
        }
        .sheet(isPresented: $showUnlockSheet) {
            UnlockSheetView()
        }
        .sheet(item: Binding(
            get: { store.pendingEnrollUri.map { EnrollWrapper(parsed: $0) } },
            set: { if $0 == nil { store.pendingEnrollUri = nil } }
        )) { wrapper in
            EnrollSheetView(parsed: wrapper.parsed)
        }
        .fileImporter(isPresented: $showFileImporter, allowedContentTypes: [.item]) { result in
            if case .success(let url) = result {
                store.uploadFile(url: url)
            }
        }
        .alert(item: $store.pendingTofuChallenge) { prompt in
            Alert(
                title: Text(prompt.pinMismatch ? "PC TLS Certificate Changed!" : "Trust Local HTTPS Certificate?"),
                message: Text(
                    "\(prompt.pinMismatch ? "The server presented a new TLS certificate. Only accept if you regenerated it on your PC." : "Compare this SHA-256 fingerprint with Desktop Control Center before trusting:")\n\n\(prompt.endpoint)\n\n\(ProfileStore.formatFingerprint(prompt.sha256))"
                ),
                primaryButton: .default(Text("Trust & Pin")) {
                    store.trustPendingCertificate()
                },
                secondaryButton: .cancel {
                    store.pendingTofuChallenge = nil
                }
            )
        }
        .onAppear {
            if store.activeProfile != nil {
                Task {
                    await store.refreshStatus()
                    await store.refreshBrightness()
                    await store.refreshCustomButtons()
                }
            }
        }
    }
}

private struct EnrollWrapper: Identifiable {
    let id = UUID()
    let parsed: ParsedEnrollUri
}

private struct TopHeaderBar: View {
    @EnvironmentObject var store: AppStore
    let onOpenQrCamera: () -> Void
    let onOpenScanner: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(store.activeProfile?.name ?? "PC Phone Remote Pro")
                        .font(.headline.bold())
                        .foregroundStyle(.primary)
                    Text(store.bannerMessage)
                        .font(.caption)
                        .foregroundColor(store.bannerIsError ? Theme.danger : Theme.success)
                }
                Spacer()
                Button(action: onOpenQrCamera) {
                    Image(systemName: "qrcode.viewfinder")
                        .foregroundColor(Theme.accent)
                        .frame(minWidth: 44, minHeight: 44)
                        .background(Theme.surface2)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                        .contentShape(Rectangle())
                }
                .accessibilityLabel("Scan QR Code")
                Button(action: onOpenScanner) {
                    Image(systemName: "antenna.radiowaves.left.and.right")
                        .foregroundColor(Theme.accent)
                        .frame(minWidth: 44, minHeight: 44)
                        .background(Theme.surface2)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                        .contentShape(Rectangle())
                }
                .accessibilityLabel("Find PC on Wi-Fi")
                Button {
                    Task {
                        await store.refreshStatus()
                        await store.refreshBrightness()
                    }
                } label: {
                    Image(systemName: "arrow.clockwise")
                        .foregroundStyle(.primary)
                        .frame(minWidth: 44, minHeight: 44)
                        .background(Theme.surface2)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                        .contentShape(Rectangle())
                }
                .accessibilityLabel("Refresh Status")
            }
        }
        .padding(.horizontal)
        .padding(.vertical, 10)
        .background(Theme.surface1)
    }
}
