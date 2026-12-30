import SwiftUI

struct SetupView: View {
    @Binding var host: String
    @Binding var editing: Bool
    @State private var draft = HostStore.host.isEmpty ? HostStore.bundledDefault : HostStore.host

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            Text("CALT")
                .font(.system(size: 42, weight: .bold))
            Text("iPhone and iPad app")
                .font(.title3.weight(.semibold))
                .foregroundStyle(Color(red: 0.53, green: 0.93, blue: 0.82))
            Text("The screens are the CALT React app. Notes, plan, and reading stay on your PC. Keep Tailscale on, then enter the private CALT address.")
                .foregroundStyle(.secondary)
            TextField("your-pc.ts.net:8443", text: $draft)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.URL)
                .padding(14)
                .background(Color.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 14))
            Button("Open CALT") {
                HostStore.host = draft
                host = HostStore.host
                editing = false
            }
            .disabled(HostStore.normalize(draft).isEmpty)
            .buttonStyle(.borderedProminent)
            .tint(Color(red: 0.53, green: 0.93, blue: 0.82))
            .foregroundStyle(Color(red: 0.06, green: 0.16, blue: 0.16))
            if !host.isEmpty {
                Button("Cancel") { editing = false }
                    .foregroundStyle(.secondary)
            }
            Spacer()
        }
        .padding(28)
        .frame(maxWidth: 560, alignment: .leading)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
    }
}
