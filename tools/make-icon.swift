// Draws the adaptive-icon foreground: a dark-green disc with a microphone punched out of it
// (transparent, so it shows the white background and the themed/monochrome icon still reads),
// 108dp canvas, artwork inside the 66dp safe zone.
//   swift tools/make-icon.swift <res dir>   → <res>/mipmap-{mdpi…xxxhdpi}/ic_launcher_fg.png
import AppKit

let res = CommandLine.arguments.dropFirst().first ?? "res"
func color(_ hex: UInt32) -> NSColor {
    NSColor(srgbRed: CGFloat((hex >> 16) & 0xFF) / 255, green: CGFloat((hex >> 8) & 0xFF) / 255,
            blue: CGFloat(hex & 0xFF) / 255, alpha: 1)
}
let green = color(0x1F6B47)

func draw(_ s: CGFloat) -> NSBitmapImageRep {
    let rep = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: Int(s), pixelsHigh: Int(s),
                               bitsPerSample: 8, samplesPerPixel: 4, hasAlpha: true, isPlanar: false,
                               colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
    NSGraphicsContext.saveGraphicsState()
    let ctx = NSGraphicsContext(bitmapImageRep: rep)!
    NSGraphicsContext.current = ctx
    let k = s / 108                                    // 1 dp in pixels; AppKit y points up
    let cx = 54 * k, cy = 54 * k

    // Disc, radius 28 dp (safe zone radius is 33 dp).
    green.setFill()
    NSBezierPath(ovalIn: NSRect(x: cx - 28 * k, y: cy - 28 * k, width: 56 * k, height: 56 * k)).fill()

    // Microphone, cut out of the disc.
    ctx.compositingOperation = .clear
    NSColor.black.setFill()
    NSColor.black.setStroke()
    let capW = 12 * k, capH = 21 * k, capY = cy - 2 * k   // capsule bottom
    NSBezierPath(roundedRect: NSRect(x: cx - capW / 2, y: capY, width: capW, height: capH),
                 xRadius: capW / 2, yRadius: capW / 2).fill()
    let cup = NSBezierPath()                           // U-shaped holder around the capsule
    cup.appendArc(withCenter: NSPoint(x: cx, y: capY + 6 * k), radius: 10 * k, startAngle: 180, endAngle: 360)
    cup.lineWidth = 3.2 * k
    cup.lineCapStyle = .round
    cup.stroke()
    let stem = NSBezierPath()
    stem.move(to: NSPoint(x: cx, y: capY - 4 * k))
    stem.line(to: NSPoint(x: cx, y: capY - 10 * k))
    stem.move(to: NSPoint(x: cx - 6 * k, y: capY - 10 * k))
    stem.line(to: NSPoint(x: cx + 6 * k, y: capY - 10 * k))
    stem.lineWidth = 3.2 * k
    stem.lineCapStyle = .round
    stem.stroke()

    NSGraphicsContext.restoreGraphicsState()
    return rep
}

for (dir, px) in [("mdpi", 108), ("hdpi", 162), ("xhdpi", 216), ("xxhdpi", 324), ("xxxhdpi", 432)] {
    let folder = "\(res)/mipmap-\(dir)"
    try? FileManager.default.createDirectory(atPath: folder, withIntermediateDirectories: true)
    try! draw(CGFloat(px)).representation(using: .png, properties: [:])!
        .write(to: URL(fileURLWithPath: "\(folder)/ic_launcher_fg.png"))
}
