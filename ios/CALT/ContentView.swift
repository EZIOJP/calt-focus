import SwiftUI

struct ContentView: View {
    @State private var host = HostStore.host
    @State private var editingHost = false
    @ObservedObject private var blocks = BlockStore.shared

    var body: some View {
        Group {
            if host.isEmpty || editingHost {
                SetupView(host: $host, editing: $editingHost)
            } else {
                ZStack(alignment: .topTrailing) {
                    WebAppView(host: host)
                        .ignoresSafeArea()
                    Button {
                        editingHost = true
                    } label: {
                        Image(systemName: "gearshape.fill")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(Color(red: 0.53, green: 0.93, blue: 0.82))
                            .padding(10)
                            .background(.black.opacity(0.35), in: Circle())
                    }
                    .padding(.top, 10)
                    .padding(.trailing, 12)
                    .accessibilityLabel("PC connection")
                }
            }
        }
        .background(Color(red: 0.04, green: 0.09, blue: 0.13))
        .sheet(isPresented: $blocks.picking) {
            BlockPicker()
        }
        .task {
            blocks.refreshAuth()
            while !Task.isCancelled {
                await blocks.syncFromPC()
                try? await Task.sleep(nanoseconds: 30_000_000_000)
            }
        }
    }
}
