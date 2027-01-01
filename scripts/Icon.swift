// Run from the repository root with "swift scripts/Icon.swift" on macOS.
// Rasterize the sailboat directly at each platform's native sizes.
import AppKit
import Foundation

let root = URL(fileURLWithPath: FileManager.default.currentDirectoryPath, isDirectory: true)
func artwork(_ name: String) throws -> NSImageRep {
    let data = try Data(contentsOf: root.appendingPathComponent("assets/\(name).svg"))
    guard let image = NSImage(data: data)?.representations.first else {
        throw CocoaError(.fileReadCorruptFile)
    }
    return image
}
let mark = try artwork("Yuntu")
let smallMark = try artwork("Yuntu-small")
let ink = NSColor(srgbRed: 5/255, green: 6/255, blue: 12/255, alpha: 1)
let files = FileManager.default
let scratch = files.temporaryDirectory.appendingPathComponent(UUID().uuidString)
defer { try? files.removeItem(at: scratch) }

func gray(_ value: CGFloat) -> NSColor {
    NSColor(srgbRed: value, green: value, blue: value, alpha: 1)
}

func tile(_ rect: NSRect, pixels: Int, rounded: Bool = true, shadowed: Bool = true) {
    let radius = rounded ? rect.width * 0.225 : 0
    let path = NSBezierPath(roundedRect: rect, xRadius: radius, yRadius: radius)
    if shadowed {
        NSGraphicsContext.saveGraphicsState()
        let shadow = NSShadow()
        shadow.shadowColor = NSColor.black.withAlphaComponent(0.25)
        shadow.shadowBlurRadius = rect.width * 0.028
        shadow.shadowOffset = CGSize(width: 0, height: -rect.width * 0.015)
        shadow.set()
        ink.setFill()
        path.fill()
        NSGraphicsContext.restoreGraphicsState()
    }
    ink.setFill()
    path.fill()
    let symbol = pixels <= 40 ? smallMark : mark
    symbol.draw(in: rect)
}

// A silver disk with a smaller copy of the app icon for the mounted DMG.
func volume(_ pixels: Int) {
    let chassis = NSBezierPath(roundedRect: NSRect(x: 81, y: 90, width: 862, height: 832),
                               xRadius: 128, yRadius: 128)
    NSGradient(colors: [gray(0.42), gray(0.86), gray(0.62), gray(0.91), gray(0.45)])!
        .draw(in: chassis, angle: 0)
    let face = NSBezierPath(roundedRect: NSRect(x: 81, y: 178, width: 862, height: 760),
                            xRadius: 128, yRadius: 128)
    NSGradient(colors: [gray(0.83), gray(0.97), gray(0.72)])!.draw(in: face, angle: 38)
    face.lineWidth = 6
    gray(0.92).setStroke()
    face.stroke()
    tile(NSRect(x: 220, y: 267, width: 584, height: 584), pixels: pixels * 584 / 1024)
    gray(0.17).setFill()
    NSBezierPath(roundedRect: NSRect(x: 620, y: 123, width: 118, height: 24), xRadius: 12, yRadius: 12).fill()
    NSColor(srgbRed: 0.52, green: 1, blue: 0.72, alpha: 1).setFill()
    NSBezierPath(ovalIn: NSRect(x: 782, y: 121, width: 28, height: 28)).fill()
}

enum Surface { case desktop, appleMobile, legacyAndroid, foreground, disk }

// Check the outer corner of every nontransparent pixel, including the
// antialiasing fringe. A square bounding box alone misses round launchers.
func checkAdaptiveLayer(_ context: CGContext) {
    let n = context.width
    let bytes = context.data!.assumingMemoryBound(to: UInt8.self)
    let center = Double(n) / 2
    let radius = Double(n) * 33 / 108
    for y in 0..<n {
        for x in 0..<n where bytes[y * context.bytesPerRow + 4 * x + 3] != 0 {
            let dx = abs(Double(x) + 0.5 - center) + 0.5
            let dy = abs(Double(y) + 0.5 - center) + 0.5
            precondition(hypot(dx, dy) <= radius, "Android icon exceeds the 66 dp safe circle")
        }
    }
}

func png(_ pixels: Int, _ surface: Surface = .desktop) -> Data {
    let alpha: CGImageAlphaInfo = surface == .appleMobile ? .noneSkipLast : .premultipliedLast
    let context = CGContext(data: nil, width: pixels, height: pixels, bitsPerComponent: 8,
        bytesPerRow: 0, space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: alpha.rawValue)!
    NSGraphicsContext.saveGraphicsState()
    NSGraphicsContext.current = NSGraphicsContext(cgContext: context, flipped: false)
    let scale = CGFloat(pixels) / 1024
    context.scaleBy(x: scale, y: scale)
    switch surface {
    case .desktop:
        tile(NSRect(x: 89, y: 92, width: 846, height: 846), pixels: pixels)
    case .appleMobile:
        tile(NSRect(x: 0, y: 0, width: 1024, height: 1024), pixels: pixels,
             rounded: false, shadowed: false)
    case .legacyAndroid:
        tile(NSRect(x: 48, y: 48, width: 928, height: 928), pixels: pixels, shadowed: false)
    case .foreground:
        // Place the complete icon canvas within the middle 72 dp of 108 dp.
        // The SVG's own margins keep the sail tips inside the 66 dp safe circle.
        let inset = 1024.0 * 18 / 108
        mark.draw(in: NSRect(x: 0, y: 0, width: 1024, height: 1024).insetBy(dx: inset, dy: inset))
    case .disk:
        volume(pixels)
    }
    NSGraphicsContext.restoreGraphicsState()
    if surface == .foreground { checkAdaptiveLayer(context) }
    return NSBitmapImageRep(cgImage: context.makeImage()!).representation(using: .png, properties: [:])!
}

func icns(_ name: String, _ surface: Surface) throws {
    let folder = scratch.appendingPathComponent(name + ".iconset")
    try files.createDirectory(at: folder, withIntermediateDirectories: true)
    for size in [16, 32, 128, 256, 512] {
        for scale in [1, 2] {
            let file = "icon_\(size)x\(size)\(scale == 2 ? "@2x" : "").png"
            try png(size * scale, surface).write(to: folder.appendingPathComponent(file))
        }
    }
    let compiler = Process()
    compiler.executableURL = URL(fileURLWithPath: "/usr/bin/iconutil")
    compiler.arguments = ["-c", "icns", folder.path, "-o", "assets/\(name).icns"]
    try compiler.run()
    compiler.waitUntilExit()
    if compiler.terminationStatus != 0 {
        throw NSError(domain: "iconutil", code: Int(compiler.terminationStatus))
    }
}

// ICO directory with one PNG payload per resolution.
func windowsIcon() -> Data {
    let sizes = [16, 24, 32, 48, 64, 128, 256]
    var header = Data([0, 0, 1, 0, UInt8(sizes.count), 0])
    var payload = Data()
    for size in sizes {
        let frame = png(size)
        let width = UInt8(truncatingIfNeeded: size)
        header.append(contentsOf: [width, width, 0, 0, 1, 0, 32, 0])
        for value in [frame.count, 6 + 16 * sizes.count + payload.count] {
            withUnsafeBytes(of: UInt32(value).littleEndian) { header.append(contentsOf: $0) }
        }
        payload.append(frame)
    }
    return header + payload
}

func appleMobileIcons() throws {
    let folder = root.appendingPathComponent("Mobile/iOS/Assets.xcassets/AppIcon.appiconset")
    var images = [[String: String]]()
    func add(_ idiom: String, _ points: String, _ scales: [Int]) throws {
        for scale in scales {
            let file = idiom == "ios-marketing" ? "Icon.png" : "Icon-\(idiom)-\(points)@\(scale)x.png"
            let pixels = Int(Double(points)! * Double(scale))
            try png(pixels, .appleMobile).write(to: folder.appendingPathComponent(file))
            images.append(["idiom": idiom, "size": "\(points)x\(points)",
                           "scale": "\(scale)x", "filename": file])
        }
    }
    for size in ["20", "29", "40", "60"] { try add("iphone", size, [2, 3]) }
    for size in ["20", "29", "40", "76"] { try add("ipad", size, [1, 2]) }
    try add("ipad", "83.5", [2])
    try add("ios-marketing", "1024", [1])
    let catalog: [String: Any] = ["images": images, "info": ["author": "xcode", "version": 1]]
    var json = try JSONSerialization.data(withJSONObject: catalog, options: [.prettyPrinted, .sortedKeys])
    json.append(10)
    try json.write(to: folder.appendingPathComponent("Contents.json"))
}

func androidIcons() throws {
    let resources = root.appendingPathComponent("Mobile/Android/Resources")
    for (density, scale) in [("mdpi", 1.0), ("hdpi", 1.5), ("xhdpi", 2), ("xxhdpi", 3), ("xxxhdpi", 4)] {
        let legacy = resources.appendingPathComponent("mipmap-\(density)")
        let layers = resources.appendingPathComponent("drawable-\(density)")
        try files.createDirectory(at: legacy, withIntermediateDirectories: true)
        try files.createDirectory(at: layers, withIntermediateDirectories: true)
        try png(Int(48 * scale), .legacyAndroid).write(to: legacy.appendingPathComponent("awalegado.png"))
        try png(Int(108 * scale), .foreground).write(to: layers.appendingPathComponent("yuntu_foreground.png"))
    }
}

try icns("AwALegado", .desktop)
try icns("DmgVolume", .disk)
try windowsIcon().write(to: root.appendingPathComponent("assets/AwALegado.ico"))
try png(256).write(to: root.appendingPathComponent("assets/awalegado.png"))
try appleMobileIcons()
try androidIcons()
