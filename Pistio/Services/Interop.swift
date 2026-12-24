import Foundation
import Shared

// Swift conveniences over the Kotlin Multiplatform `Shared` framework.
// Kotlin exports Int as Int32, nullable numbers as KotlinDouble?/KotlinInt?, enums as classes
// (so switches need a `default`), and has no default arguments: PistioCore fills those in.

extension Double {
    /// Kotlin times are epoch seconds.
    var date: Date { Date(timeIntervalSince1970: self) }
}

extension Date {
    var epoch: Double { timeIntervalSince1970 }
}

// Kotlin data classes are NSObject subclasses with isEqual/hash, so they're already Hashable.
extension MapWay: Identifiable {}
extension ShakePerson: Identifiable {}
extension PointOfInterest: Identifiable {}
extension Contribution: Identifiable {}
extension DaySummary: Identifiable {}
extension ResortInfo: Identifiable {}
extension MapLabel: Identifiable {}

extension ContributionKind {
    /// `ContributionKind.NAME` clashes with the enum's `name` property in Objective-C.
    static let nameFix = PistioCore.shared.contributionKind(name: "NAME")
}

extension SkiDayStats {
    static var empty: SkiDayStats { PistioCore.shared.emptyStats }
}
