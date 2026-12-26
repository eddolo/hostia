import AppKit

final class Hostia: NSObject, NSApplicationDelegate {
    private let hub = Process()
    private let output = Pipe()
    private var item: NSStatusItem!
    private var ready = false
    private var stopping = false
    private let dashboard = NSMenuItem(title: "Starting Hostia…", action: #selector(Hostia.openDashboard), keyEquivalent: "o")

    func applicationDidFinishLaunching(_ notification: Notification) {
        item = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        item.button?.title = "Hostia"
        item.button?.image = NSApp.applicationIconImage.copy() as? NSImage
        item.button?.image?.size = NSSize(width: 18, height: 18)
        item.button?.imagePosition = .imageLeading
        let menu = NSMenu()
        menu.autoenablesItems = false
        dashboard.isEnabled = false
        menu.addItem(dashboard)
        menu.addItem(withTitle:"Open offline guide", action:#selector(help), keyEquivalent:"")
        menu.addItem(.separator())
        menu.addItem(withTitle:"Stop hub and quit…", action:#selector(stop), keyEquivalent:"q")
        for entry in menu.items { entry.target = self }
        item.menu = menu
        guard let binary = Bundle.main.url(forAuxiliaryExecutable: "hostia-hub") else { fail(); return }
        hub.executableURL = binary
        var env = ProcessInfo.processInfo.environment
        let storage = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        env["XDG_DATA_HOME"] = storage.path
        env["PATH"] = "/usr/bin:/bin:/usr/sbin:/sbin:/opt/homebrew/bin:/usr/local/bin"
        hub.environment = env
        hub.standardOutput = output
        hub.standardInput = FileHandle.nullDevice
        hub.terminationHandler = { _ in DispatchQueue.main.async { if !self.stopping { self.fail() } } }
        do { try hub.run() } catch { fail(); return }
        DispatchQueue.global().async {
            var data = Data()
            while data.count < 4096 {
                let next = self.output.fileHandleForReading.availableData
                if next.isEmpty { return }
                data.append(next)
                if String(decoding: data, as: UTF8.self).contains("Hostia running at") {
                    DispatchQueue.main.async {
                        guard self.hub.isRunning else { return }
                        self.ready = true
                        self.dashboard.title = "Open dashboard"
                        self.dashboard.isEnabled = true
                        self.openDashboard()
                    }
                    return
                }
            }
        }
    }
    @objc func openDashboard() {
        if ready && hub.isRunning { NSWorkspace.shared.open(URL(string:"http://127.0.0.1:47831/")!) }
    }
    @objc func help() {
        if let url = Bundle.main.url(forResource:"Hostia-Guide", withExtension:"html") { NSWorkspace.shared.open(url) }
    }
    private func fail() {
        let alert = NSAlert()
        alert.messageText = ready ? "The Hostia hub has stopped." : "Hostia could not start."
        alert.informativeText = "Check for another running hub and verify access to your Application Support folder. This preview cannot unlock an encrypted hub."
        alert.addButton(withTitle:"Close")
        alert.addButton(withTitle:"Open guide")
        if alert.runModal() == .alertSecondButtonReturn { help() }
        NSApp.terminate(nil)
    }
    @objc func stop() {
        let alert = NSAlert()
        alert.messageText = "Stop sharing and quit Hostia?"
        alert.informativeText = "Everyone will disconnect. Finish any backup or transfer first."
        alert.addButton(withTitle:"Cancel")
        alert.addButton(withTitle:"Stop hub")
        if alert.runModal() == .alertSecondButtonReturn { NSApp.terminate(nil) }
    }
    func applicationWillTerminate(_ notification: Notification) {
        stopping = true
        if hub.isRunning { hub.terminate(); hub.waitUntilExit() }
    }
}
let app = NSApplication.shared
let delegate = Hostia()
app.delegate = delegate
app.setActivationPolicy(.accessory)
app.run()
