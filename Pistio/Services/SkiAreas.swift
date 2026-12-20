import Foundation
import Shared

/// Every ski area in the world, from the bundled catalog (shared/catalog/skiareas.tsv, ~300 KB): read once, on first use.
enum SkiAreas {
    static let catalog: SkiAreaCatalog = {
        guard let url = Bundle.main.url(forResource: "skiareas", withExtension: "tsv"),
              let tsv = try? String(contentsOf: url, encoding: .utf8) else { return SkiAreaCatalog.companion.EMPTY }
        return SkiAreaCatalog.companion.parse(tsv: tsv)
    }()
}
