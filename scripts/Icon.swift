// Render the layered book mark directly at every macOS icon size.
import Foundation
import CoreGraphics
import ImageIO

let folder = URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
func color(_ rgb: Int, alpha: Double = 1) -> CGColor {
    CGColor(red: Double(rgb >> 16) / 255, green: Double(rgb >> 8 & 255) / 255,
            blue: Double(rgb & 255) / 255, alpha: alpha)
}
func render(_ points: Int, _ factor: Int) {
    let pixels = points * factor
    let context = CGContext(data: nil, width: pixels, height: pixels, bitsPerComponent: 8,
        bytesPerRow: 0, space: CGColorSpace(name: CGColorSpace.sRGB)!,
        bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    let sc = Double(pixels) / 1024
    context.translateBy(x: 0, y: Double(pixels))
    context.scaleBy(x: sc, y: -sc)
    let shell = CGPath(roundedRect: CGRect(x: 89, y: 86, width: 846, height: 846),
                       cornerWidth: 192, cornerHeight: 192, transform: nil)
    context.saveGState()
    context.setShadow(offset: CGSize(width: 0, height: -13 * sc), blur: 23 * sc, color: color(0x000000, alpha: 0.26))
    context.setFillColor(color(0x181818))
    context.addPath(shell)
    context.fillPath()
    context.restoreGState()
    context.saveGState()
    context.addPath(shell)
    context.clip()
    let grad = CGGradient(colorsSpace: CGColorSpace(name: CGColorSpace.sRGB),
        colors: [color(0x424242),color(0x090909)] as CFArray, locations: [0,1])!
    context.drawLinearGradient(grad, start: CGPoint(x: 240, y: 90), end: CGPoint(x: 610, y: 930), options: [.drawsBeforeStartLocation,.drawsAfterEndLocation])
    context.restoreGState()
    // Silvery leaves above two white pages, echoing the in-window mark.
    for right in [false,true] {
        context.saveGState()
        if right { context.translateBy(x: 1024, y: 0); context.scaleBy(x: -1, y: 1) }
        context.setFillColor(color(right ? 0x929292 : 0xb0b0b0))
        context.move(to: CGPoint(x: 292, y: 237))
        context.addQuadCurve(to: CGPoint(x: 512,y: 327),control: CGPoint(x: 405,y: 235))
        context.addLine(to: CGPoint(x: 512,y: 398))
        context.addQuadCurve(to: CGPoint(x: 292,y: 306),control: CGPoint(x: 395,y: 311))
        context.closePath()
        context.fillPath()
        context.setFillColor(color(right ? 0xe2e2e2 : 0xffffff))
        context.move(to: CGPoint(x: 226, y: 343))
        context.addQuadCurve(to: CGPoint(x: 491,y: 445),control: CGPoint(x: 360,y: 344))
        context.addLine(to: CGPoint(x: 491,y: 762))
        context.addQuadCurve(to: CGPoint(x: 226,y: 669),control: CGPoint(x: 380,y: 669))
        context.closePath()
        context.fillPath()
        context.restoreGState()
    }
    let file = folder.appendingPathComponent("icon_\(points)x\(points)\(factor == 2 ? "@2x" : "").png")
    let destination = CGImageDestinationCreateWithURL(file as CFURL, "public.png" as CFString, 1, nil)!
    CGImageDestinationAddImage(destination, context.makeImage()!, nil)
    precondition(CGImageDestinationFinalize(destination))
}
for points in [16,32,128,256,512] { render(points, 1); render(points, 2) }
