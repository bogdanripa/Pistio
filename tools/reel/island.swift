// island <with.png> <picture.png>…: the Dynamic Island of a picture that has it on one plain colour, put on the pictures that lack it
import CoreGraphics
import ImageIO
import Foundation
let a = CommandLine.arguments
func load(_ p: String) -> CGImage { CGImageSourceCreateImageAtIndex(CGImageSourceCreateWithURL(URL(fileURLWithPath: p) as CFURL, nil)!, 0, nil)! }
func ctx(_ i: CGImage) -> CGContext { let c = CGContext(data: nil, width: i.width, height: i.height, bitsPerComponent: 8, bytesPerRow: i.width*4, space: i.colorSpace!, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!; c.draw(i, in: CGRect(x: 0, y: 0, width: i.width, height: i.height)); return c }
let w1 = ctx(load(a[1])), w = w1.width
let p1 = w1.data!.assumingMemoryBound(to: UInt8.self)
let xs = 440..<880, ys = 25..<170
var keep = [Double]()
for y in ys { for x in xs { let i = (y*w+x)*4, e = (y*w+440)*4; let s0 = (0..<3).reduce(0) { $0+Int(p1[e+$1]) }, s1 = (0..<3).reduce(0) { $0+Int(p1[i+$1]) }; keep.append(s0 < 30 ? 1 : min(1, Double(s1)/Double(s0))) } }
print("black", keep.filter { $0 < 0.05 }.count, "edge", keep.filter { $0 >= 0.05 && $0 < 0.97 }.count)
for f in a.dropFirst(2) {
  let c = ctx(load(f)); guard c.width == w else { print("size?", f); continue }
  let n = c.data!.assumingMemoryBound(to: UInt8.self)
  let m = (90*w+660)*4; if max(n[m], n[m+1], n[m+2]) < 13 { continue }
  var k = 0
  for y in ys { for x in xs { let i = (y*w+x)*4; for j in 0..<3 { n[i+j] = UInt8(Double(n[i+j])*keep[k]) }; k += 1 } }
  let d = CGImageDestinationCreateWithURL(URL(fileURLWithPath: f) as CFURL, "public.png" as CFString, 1, nil)!
  CGImageDestinationAddImage(d, c.makeImage()!, nil); print(CGImageDestinationFinalize(d), (f as NSString).lastPathComponent)
}
