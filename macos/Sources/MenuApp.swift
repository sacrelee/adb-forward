import AppKit
import SwiftUI
import Combine

@MainActor
func statusIcon(_ phase: Phase) -> NSImage {
    let badge: String
    let tint: NSColor
    switch phase {
    case .active: (badge, tint) = ("checkmark", .systemGreen)
    case .starting, .waiting: (badge, tint) = ("arrow.clockwise", .systemOrange)
    case .stopped: (badge, tint) = ("minus", .lightGray)
    case .failed: (badge, tint) = ("exclamationmark", .systemRed)
    }
    return NSImage(size: NSSize(width: 23, height: 19), flipped: false) { _ in
        NSColor.labelColor.setStroke()
        let terminal = NSBezierPath(roundedRect: CGRect(x: 1.4, y: 3.9, width: 17.3, height: 13),
                                    xRadius: 2.6, yRadius: 2.6)
        terminal.lineWidth = 1.75
        terminal.stroke()
        let prompt = NSBezierPath()
        prompt.move(to: CGPoint(x: 5.2, y: 13))
        prompt.line(to: CGPoint(x: 8, y: 10.4))
        prompt.line(to: CGPoint(x: 5.2, y: 7.8))
        prompt.lineWidth = 1.8
        prompt.lineJoinStyle = .round
        prompt.lineCapStyle = .round
        prompt.stroke()
        let rect = CGRect(x: 11.5, y: 0, width: 11, height: 11)
        NSGraphicsContext.saveGraphicsState()
        NSGraphicsContext.current?.compositingOperation = .clear
        NSBezierPath(ovalIn: rect.insetBy(dx: -1, dy: -1)).fill()
        NSGraphicsContext.restoreGraphicsState()
        tint.setFill()
        NSBezierPath(ovalIn: rect).fill()
        let config = NSImage.SymbolConfiguration(pointSize: 8, weight: .heavy)
            .applying(.init(paletteColors: [.black]))
        if let mark = NSImage(systemSymbolName: badge, accessibilityDescription: nil)?.withSymbolConfiguration(config) {
            let size = mark.size
            let scale = min(9 / size.width, 9 / size.height)
            let w = size.width * scale, h = size.height * scale
            mark.draw(in: CGRect(x: rect.midX - w/2, y: rect.midY - h/2, width: w, height: h))
        }
        return true
    }
}

@MainActor
final class MenuApp: NSObject, NSApplicationDelegate {
    private let tunnel = Tunnel()
    private let popover = NSPopover()
    private var item: NSStatusItem!
    private var observation: AnyCancellable?
    private var authentication: AnyCancellable?

    func applicationDidFinishLaunching(_ notification: Notification) {
        NSApp.setActivationPolicy(.accessory)
        installShortcuts()
        item = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        let button = item.button!
        button.target = self
        button.action = #selector(togglePanel)
        observation = tunnel.$phase.sink { phase in
            button.image = statusIcon(phase)
            let description = "ADB 转发 · " + phase.name
            button.toolTip = [description, phase.reason].compactMap { $0 }.joined(separator: "\n")
            button.setAccessibilityLabel(description)
        }
        popover.behavior = .transient
        popover.animates = false
        authentication = tunnel.$needsPassword.combineLatest(tunnel.$pendingKey)
            .map { needs, key in needs || key != nil }.removeDuplicates().filter { $0 }
            .receive(on: DispatchQueue.main).sink { [weak self] _ in
                guard let self, self.tunnel.needsPassword || self.tunnel.pendingKey != nil, !self.popover.isShown else { return }
                self.togglePanel()
            }
    }

    @objc private func togglePanel() {
        if popover.isShown { popover.performClose(nil); return }
        guard let button = item.button else { return }
        let panel = Panel(tunnel: tunnel, close: { [weak self] in self?.popover.performClose(nil) },
                          quit: { NSApp.terminate(nil) })
        let host = NSHostingController(rootView: panel)
        host.sizingOptions = [.preferredContentSize]
        popover.contentViewController = host
        NSApp.activate(ignoringOtherApps: true)
        popover.show(relativeTo: button.bounds, of: button, preferredEdge: .minY)
        host.view.window?.makeKey()
    }

    func applicationShouldTerminate(_ sender: NSApplication) -> NSApplication.TerminateReply {
        tunnel.quit { DispatchQueue.main.async { sender.reply(toApplicationShouldTerminate: true) } }
        return .terminateLater
    }

    private func installShortcuts() {
        let bar = NSMenu()
        let app = NSMenu()
        bar.addItem(withTitle: "", action: nil, keyEquivalent: "").submenu = app
        app.addItem(withTitle: "退出 ADB 转发", action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q")
        let edit = NSMenu(title: "编辑")
        bar.addItem(withTitle: "", action: nil, keyEquivalent: "").submenu = edit
        edit.addItem(withTitle: "剪切", action: #selector(NSText.cut(_:)), keyEquivalent: "x")
        edit.addItem(withTitle: "复制", action: #selector(NSText.copy(_:)), keyEquivalent: "c")
        edit.addItem(withTitle: "粘贴", action: #selector(NSText.paste(_:)), keyEquivalent: "v")
        edit.addItem(withTitle: "全选", action: #selector(NSText.selectAll(_:)), keyEquivalent: "a")
        NSApp.mainMenu = bar
    }
}
