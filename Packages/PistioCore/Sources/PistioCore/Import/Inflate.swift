import Foundation

/// A small, dependency-free raw DEFLATE (RFC 1951) decoder, modelled on zlib's `puff`.
/// Used to read ZIP containers such as Ski Tracks `.skiz` backups without relying on
/// platform-specific compression frameworks.
public enum Inflate {
    public enum Error: Swift.Error { case truncated, invalidBlockType, invalidCode, invalidDistance, invalidLengths }

    public static func decompress(_ input: [UInt8], expectedSize: Int? = nil) throws -> [UInt8] {
        var s = State(input: input)
        if let n = expectedSize { s.out.reserveCapacity(n) }
        var last = 0
        repeat {
            last = try s.bits(1)
            switch try s.bits(2) {
            case 0: try s.stored()
            case 1: try s.codes(Fixed.shared.lit, Fixed.shared.dist)
            case 2: try s.dynamic()
            default: throw Error.invalidBlockType
            }
        } while last == 0
        return s.out
    }

    struct Huffman {
        var count = [Int](repeating: 0, count: 16)
        var symbol: [Int]

        init(lengths: [Int]) throws {
            symbol = [Int](repeating: 0, count: lengths.count)
            for l in lengths { count[l] += 1 }
            if count[0] == lengths.count { return } // no codes: allowed, will fail on use
            var left = 1
            for len in 1..<16 {
                left <<= 1
                left -= count[len]
                if left < 0 { throw Error.invalidLengths }
            }
            var offs = [Int](repeating: 0, count: 16)
            for len in 1..<15 { offs[len + 1] = offs[len] + count[len] }
            for (sym, l) in lengths.enumerated() where l != 0 {
                symbol[offs[l]] = sym
                offs[l] += 1
            }
        }
    }

    final class Fixed {
        static let shared = Fixed()
        let lit: Huffman
        let dist: Huffman
        private init() {
            var l = [Int](repeating: 8, count: 288)
            for i in 144..<256 { l[i] = 9 }
            for i in 256..<280 { l[i] = 7 }
            lit = try! Huffman(lengths: l)
            dist = try! Huffman(lengths: [Int](repeating: 5, count: 30))
        }
    }

    static let lbase = [3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31,
                        35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258]
    static let lext = [0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2,
                       3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0]
    static let dbase = [1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193,
                        257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145,
                        8193, 12289, 16385, 24577]
    static let dext = [0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6,
                       7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13]

    struct State {
        let input: [UInt8]
        var pos = 0
        var bitbuf = 0
        var bitcnt = 0
        var out: [UInt8] = []

        init(input: [UInt8]) { self.input = input }

        mutating func bits(_ need: Int) throws -> Int {
            var val = bitbuf
            while bitcnt < need {
                guard pos < input.count else { throw Error.truncated }
                val |= Int(input[pos]) << bitcnt
                pos += 1
                bitcnt += 8
            }
            bitbuf = val >> need
            bitcnt -= need
            return val & ((1 << need) - 1)
        }

        mutating func stored() throws {
            bitbuf = 0
            bitcnt = 0
            guard pos + 4 <= input.count else { throw Error.truncated }
            let len = Int(input[pos]) | Int(input[pos + 1]) << 8
            let nlen = Int(input[pos + 2]) | Int(input[pos + 3]) << 8
            pos += 4
            guard len == (~nlen & 0xffff) else { throw Error.invalidLengths }
            guard pos + len <= input.count else { throw Error.truncated }
            out.append(contentsOf: input[pos..<pos + len])
            pos += len
        }

        mutating func decode(_ h: Huffman) throws -> Int {
            var code = 0, first = 0, index = 0
            for len in 1..<16 {
                code |= try bits(1)
                let count = h.count[len]
                if code - count < first { return h.symbol[index + (code - first)] }
                index += count
                first += count
                first <<= 1
                code <<= 1
            }
            throw Error.invalidCode
        }

        mutating func codes(_ lencode: Huffman, _ distcode: Huffman) throws {
            while true {
                var symbol = try decode(lencode)
                if symbol < 256 {
                    out.append(UInt8(symbol))
                } else if symbol == 256 {
                    return
                } else {
                    symbol -= 257
                    guard symbol < 29 else { throw Error.invalidCode }
                    let len = Inflate.lbase[symbol] + (try bits(Inflate.lext[symbol]))
                    let dsym = try decode(distcode)
                    guard dsym < 30 else { throw Error.invalidDistance }
                    let dist = Inflate.dbase[dsym] + (try bits(Inflate.dext[dsym]))
                    guard dist <= out.count else { throw Error.invalidDistance }
                    let start = out.count - dist
                    for i in 0..<len { out.append(out[start + i]) }
                }
            }
        }

        mutating func dynamic() throws {
            let order = [16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15]
            let nlen = try bits(5) + 257
            let ndist = try bits(5) + 1
            let ncode = try bits(4) + 4
            guard nlen <= 286, ndist <= 30 else { throw Error.invalidLengths }
            var lengths = [Int](repeating: 0, count: 19)
            for i in 0..<ncode { lengths[order[i]] = try bits(3) }
            let lencode = try Huffman(lengths: lengths)
            var all = [Int]()
            all.reserveCapacity(nlen + ndist)
            while all.count < nlen + ndist {
                let sym = try decode(lencode)
                if sym < 16 {
                    all.append(sym)
                } else {
                    var len = 0
                    var rep: Int
                    if sym == 16 {
                        guard let prev = all.last else { throw Error.invalidLengths }
                        len = prev
                        rep = 3 + (try bits(2))
                    } else if sym == 17 {
                        rep = 3 + (try bits(3))
                    } else {
                        rep = 11 + (try bits(7))
                    }
                    guard all.count + rep <= nlen + ndist else { throw Error.invalidLengths }
                    all.append(contentsOf: repeatElement(len, count: rep))
                }
            }
            guard all[256] != 0 else { throw Error.invalidLengths }
            let lit = try Huffman(lengths: Array(all[0..<nlen]))
            let dist = try Huffman(lengths: Array(all[nlen...]))
            try codes(lit, dist)
        }
    }
}
