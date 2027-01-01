import SwiftUI

@main struct TVApp: App {
    @StateObject private var tv = TVClient()

    var body: some Scene {
        WindowGroup {
            TVSession(tv:tv) {
                TVRemoteView(tv:tv) { EmptyView() }
            }
        }
    }
}
