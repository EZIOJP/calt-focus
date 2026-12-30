import FamilyControls
import SwiftUI

struct BlockPicker: View {
    @ObservedObject var blocks = BlockStore.shared

    var body: some View {
        NavigationStack {
            FamilyActivityPicker(selection: $blocks.selection)
                .navigationTitle("Apps to shield")
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Save") {
                            blocks.saveSelection()
                            blocks.picking = false
                        }
                    }
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Cancel") { blocks.picking = false }
                    }
                }
        }
    }
}
