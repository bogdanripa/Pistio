import Foundation

/// Minimal read-only ZIP reader (stored and deflated entries) using the central directory.
public struct ZipArchive {
    public struct Entry: Sendable {
        public let path: String
        let method: UInt16
        let compressedSize: Int
        let uncompressedSize: Int
        let localHeaderOffset: Int
    }

    public enum Error: Swift.Error { case notAZip, corrupt, unsupportedMethod(UInt16) }

    private let bytes: [UInt8]
    public let entries: [Entry]

    public static func isZip(_ data: Data) -> Bool {
        data.count >= 4 && data.prefix(4).elementsEqual([0x50, 0x4b, 0x03, 0x04])
    }

    public init(data: Data) throws {
        bytes = [UInt8](data)
        guard bytes.count >= 22 else { throw Error.notAZip }
        // Locate End Of Central Directory record (search back over a possible comment).
        var eocd = -1
        let lowest = max(0, bytes.count - 22 - 65_535)
        var i = bytes.count - 22
        while i >= lowest {
            if bytes[i] == 0x50, bytes[i + 1] == 0x4b, bytes[i + 2] == 0x05, bytes[i + 3] == 0x06 { eocd = i; break }
            i -= 1
        }
        guard eocd >= 0 else { throw Error.notAZip }
        let count = Int(Self.u16(bytes, eocd + 10))
        var p = Int(Self.u32(bytes, eocd + 16))
        var list: [Entry] = []
        for _ in 0..<count {
            guard p + 46 <= bytes.count, Self.u32(bytes, p) == 0x0201_4b50 else { throw Error.corrupt }
            let method = Self.u16(bytes, p + 10)
            let csize = Int(Self.u32(bytes, p + 20))
            let usize = Int(Self.u32(bytes, p + 24))
            let nameLen = Int(Self.u16(bytes, p + 28))
            let extraLen = Int(Self.u16(bytes, p + 30))
            let commentLen = Int(Self.u16(bytes, p + 32))
            let offset = Int(Self.u32(bytes, p + 42))
            guard p + 46 + nameLen <= bytes.count else { throw Error.corrupt }
            let name = String(decoding: bytes[(p + 46)..<(p + 46 + nameLen)], as: UTF8.self)
            list.append(Entry(path: name, method: method, compressedSize: csize,
                              uncompressedSize: usize, localHeaderOffset: offset))
            p += 46 + nameLen + extraLen + commentLen
        }
        entries = list
    }

    /// Finds an entry by file name (case-insensitive, ignoring directories).
    public func entry(named name: String) -> Entry? {
        entries.first { ($0.path.split(separator: "/").last.map(String.init) ?? $0.path).lowercased() == name.lowercased() }
    }

    public func extract(_ entry: Entry) throws -> Data {
        let p = entry.localHeaderOffset
        guard p + 30 <= bytes.count, Self.u32(bytes, p) == 0x0403_4b50 else { throw Error.corrupt }
        let start = p + 30 + Int(Self.u16(bytes, p + 26)) + Int(Self.u16(bytes, p + 28))
        let end = start + entry.compressedSize
        guard end <= bytes.count else { throw Error.corrupt }
        let raw = Array(bytes[start..<end])
        switch entry.method {
        case 0: return Data(raw)
        case 8: return Data(try Inflate.decompress(raw, expectedSize: entry.uncompressedSize))
        default: throw Error.unsupportedMethod(entry.method)
        }
    }

    static func u16(_ b: [UInt8], _ i: Int) -> UInt16 { UInt16(b[i]) | UInt16(b[i + 1]) << 8 }
    static func u32(_ b: [UInt8], _ i: Int) -> UInt32 {
        UInt32(b[i]) | UInt32(b[i + 1]) << 8 | UInt32(b[i + 2]) << 16 | UInt32(b[i + 3]) << 24
    }
}
