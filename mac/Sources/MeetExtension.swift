import AppKit
import SwiftUI

/// The Chrome extension ships inside Myna, so the Meet camera needs no second download.
enum MeetExtension {
    /// Outside the app, so the browser keeps finding it when Myna is moved or updated.
    static let folder = (Demo.on ? FileManager.default.temporaryDirectory : URL.applicationSupportDirectory)
        .appending(path: "Myna/Myna for Meet", directoryHint: .isDirectory)

    /// Puts this version's extension in `folder`. The browser picks it up the next time it starts.
    static func copy() throws {
        let files = FileManager.default
        guard let bundled = Bundle.main.url(forResource: "chrome", withExtension: nil) else { throw CocoaError(.fileNoSuchFile) }
        try files.createDirectory(at: folder, withIntermediateDirectories: true)
        for file in try files.contentsOfDirectory(at: bundled, includingPropertiesForKeys: nil) {
            let target = folder.appending(path: file.lastPathComponent)
            if files.fileExists(atPath: target.path) { try files.removeItem(at: target) }
            try files.copyItem(at: file, to: target)
        }
    }

    /// Keeps an extension someone already set up in step with the app.
    static func refresh() {
        guard FileManager.default.fileExists(atPath: folder.path) else { return }
        do { try copy() } catch { NSLog("Myna: couldn't update the Meet extension: \(error)") }
    }

    /// `page` gets pasted by hand: browsers ignore links to their own pages from other apps.
    static let browsers: [(name: String, app: URL, page: String)] = [
        ("Chrome", "com.google.Chrome", "chrome://extensions"),
        ("Edge", "com.microsoft.edgemac", "edge://extensions"),
    ].compactMap { name, id, page in
        NSWorkspace.shared.urlForApplication(withBundleIdentifier: id).map { (name, $0, page) }
    }
}

struct MeetSetupView: View {
    @State private var problem: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            Text("Use your phone as the camera in Google Meet")
                .font(.title2.weight(.semibold))
                .fixedSize(horizontal: false, vertical: true)
            if let problem {
                Text(problem).foregroundStyle(.red)
            } else {
                step(1, "Copy the address of your browser's extensions page, paste it in the address bar and press Return. Then turn on Developer mode.") {
                    if MeetExtension.browsers.isEmpty {
                        Text("Install Chrome or Edge first. Meet's camera works only in those.").foregroundStyle(.secondary)
                    }
                    ForEach(MeetExtension.browsers, id: \.name) { browser in
                        Button("Copy and Open \(browser.name)") {
                            NSPasteboard.general.clearContents()
                            NSPasteboard.general.setString(browser.page, forType: .string)
                            NSWorkspace.shared.openApplication(at: browser.app, configuration: .init())
                        }
                    }
                }
                step(2, "Drag this folder onto that page. If nothing happens, click Load unpacked there and drag it into the window that opens.") {
                    Label("Myna for Meet", systemImage: "folder.fill")
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                        .background(.quaternary, in: .rect(cornerRadius: 8))
                        .onDrag { NSItemProvider(object: MeetExtension.folder as NSURL) }
                    Button("Show in Finder") { NSWorkspace.shared.activateFileViewerSelecting([MeetExtension.folder]) }
                }
                step(3, "In a Meet call, open Settings › Video and pick Myna Front Camera (phone).") { EmptyView() }
                Text("Added the extension from a zip before? Remove that one, so Meet doesn't list the phone twice.")
                    .font(.callout)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(width: 400, alignment: .leading)
        .padding(28)
        .onAppear {
            do { try MeetExtension.copy() } catch { problem = "Couldn't prepare the extension: \(error.localizedDescription)" }
        }
    }

    private func step(_ number: Int, _ text: String, @ViewBuilder actions: () -> some View) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Text("\(number).").font(.headline).monospacedDigit()
            VStack(alignment: .leading, spacing: 8) {
                Text(text).fixedSize(horizontal: false, vertical: true)
                HStack { actions() }
            }
        }
    }
}
