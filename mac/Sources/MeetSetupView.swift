import AppKit
import SwiftUI

/// Sends people to the Chrome Web Store for the extension that puts the phone's camera and mic in Meet.
struct MeetSetupView: View {
    private static let store = URL(string: "https://chromewebstore.google.com/detail/myna/bihmphnclododhgmmehjjnkihggnkmgm")!
    private static let browsers = [("Chrome", "com.google.Chrome"), ("Edge", "com.microsoft.edgemac")].compactMap { name, id in
        NSWorkspace.shared.urlForApplication(withBundleIdentifier: id).map { (name: name, app: $0) }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("Use your phone as the camera in Google Meet")
                .font(.title2.weight(.semibold))
            Text("Add Myna's free extension from the Chrome Web Store. If Edge asks, allow extensions from other stores.")
            HStack {
                if Self.browsers.isEmpty {
                    Text("Install Chrome or Edge first. Meet's camera works only in those.").foregroundStyle(.secondary)
                }
                ForEach(Self.browsers, id: \.name) { browser in
                    Button("Add to \(browser.name)") {
                        NSWorkspace.shared.open([Self.store], withApplicationAt: browser.app, configuration: .init())
                    }
                    .buttonStyle(.borderedProminent)
                }
            }
            Text("Then, in a Meet call, open Settings › Video and pick Myna Front Camera (phone).")
            Text("Added the extension from a zip or a folder before? Remove that one, so Meet doesn't list the phone twice.")
                .font(.callout)
                .foregroundStyle(.secondary)
        }
        .fixedSize(horizontal: false, vertical: true)
        .frame(width: 400, alignment: .leading)
        .padding(28)
    }
}
