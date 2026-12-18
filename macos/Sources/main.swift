import AppKit

MainActor.assumeIsolated {
    let app = NSApplication.shared
    let delegate = MenuApp()
    app.delegate = delegate
    withExtendedLifetime(delegate) { app.run() }
}
