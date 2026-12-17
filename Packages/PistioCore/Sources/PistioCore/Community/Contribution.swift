import Foundation

/// A community edit or report. Permanent facts change the catalog once verified; temporary
/// reports affect routing only while fresh and always expire.
public struct Contribution: Codable, Identifiable, Hashable, Sendable {
    public enum Kind: String, Codable, CaseIterable, Sendable {
        // Permanent map facts
        case name, number, difficulty, liftType, missingConnector, pointOfInterest
        // Temporary conditions
        case closure, longQueue, crowding, icy, hazard

        public var isTemporary: Bool {
            switch self {
            case .closure, .longQueue, .crowding, .icy, .hazard: return true
            default: return false
            }
        }

        /// How long a temporary report stays active without re-confirmation.
        public var lifetime: TimeInterval {
            switch self {
            case .longQueue, .crowding: return 45 * 60
            case .icy, .hazard: return 4 * 3600
            case .closure: return 3 * 3600
            default: return .infinity
            }
        }

        public var label: String {
            switch self {
            case .name: return "Name"
            case .number: return "Number"
            case .difficulty: return "Difficulty"
            case .liftType: return "Lift type"
            case .missingConnector: return "Missing connection"
            case .pointOfInterest: return "Restaurant / meeting point"
            case .closure: return "Closed"
            case .longQueue: return "Long queue"
            case .crowding: return "Crowded"
            case .icy: return "Icy"
            case .hazard: return "Hazard"
            }
        }
    }

    public enum Status: String, Codable, Sendable { case pending, verified, rejected, expired }

    public var id: UUID
    public var kind: Kind
    public var resortID: String
    /// The slope/lift this is about, if any.
    public var wayID: String?
    public var coordinate: Coordinate
    /// Free value: "Fortini", "53", "intermediate", "20 min".
    public var value: String
    public var authorID: String
    public var createdAt: Date
    public var confirmations: Set<String>
    public var disputes: Set<String>
    public var status: Status
    /// GPS accuracy of the reporter when submitted; poor fixes weigh less.
    public var reporterAccuracy: Double?

    public init(id: UUID = UUID(), kind: Kind, resortID: String, wayID: String?, coordinate: Coordinate, value: String,
                authorID: String, createdAt: Date = Date(), reporterAccuracy: Double? = nil) {
        self.id = id
        self.kind = kind
        self.resortID = resortID
        self.wayID = wayID
        self.coordinate = coordinate
        self.value = value
        self.authorID = authorID
        self.createdAt = createdAt
        self.confirmations = [authorID]
        self.disputes = []
        self.status = .pending
        self.reporterAccuracy = reporterAccuracy
    }

    public func expiresAt(lastConfirmed: Date? = nil) -> Date? {
        guard kind.isTemporary else { return nil }
        return (lastConfirmed ?? createdAt).addingTimeInterval(kind.lifetime)
    }

    /// Net support, from distinct users only.
    public var score: Int { confirmations.subtracting(disputes).count - disputes.subtracting(confirmations).count }
}

/// Validation rules shared by client and (future) server.
public struct ModerationPolicy: Sendable {
    /// Independent confirmations needed before a permanent fact is applied without a moderator.
    public var confirmationsForPermanent = 3
    /// Independent confirmations for a temporary report to affect routing.
    public var confirmationsForTemporary = 1
    public var disputesToReject = 2

    public init() {}

    public func evaluate(_ c: Contribution, now: Date = Date()) -> Contribution.Status {
        if c.status == .rejected { return .rejected }
        if let exp = c.expiresAt(), now > exp { return .expired }
        if c.disputes.subtracting(c.confirmations).count >= disputesToReject && c.score <= 0 { return .rejected }
        if c.status == .verified { return .verified } // moderator decision sticks
        let needed = c.kind.isTemporary ? confirmationsForTemporary : confirmationsForPermanent
        return c.confirmations.count >= needed && c.score > 0 ? .verified : .pending
    }
}

extension ResortMap {
    /// Applies verified permanent facts to the catalog. Unverified edits never touch the map,
    /// and contributions never add routable geometry here — new connectors need moderator review.
    public func applying(_ contributions: [Contribution], policy: ModerationPolicy = ModerationPolicy(),
                         now: Date = Date()) -> ResortMap {
        var m = self
        for c in contributions where c.resortID == id && !c.kind.isTemporary
            && policy.evaluate(c, now: now) == .verified {
            guard let wid = c.wayID, var way = m.ways[wid] else { continue }
            switch c.kind {
            case .name: way.name = c.value
            case .number: way.ref = c.value
            case .difficulty:
                if case .piste = way.kind, let d = PisteDifficulty.parse(c.value) { way.kind = .piste(d) }
            case .liftType:
                if case .lift = way.kind, let t = LiftType(rawValue: c.value) { way.kind = .lift(t) }
            default: continue
            }
            if way.provenance == .openStreetMap || way.provenance == .inferred { way.provenance = .community }
            m.ways[wid] = way
        }
        return m
    }
}

extension RoutingConditions {
    /// Folds active temporary reports into routing: verified closures avoid the way,
    /// queue reports add their reported minutes (or 10 min by default).
    public mutating func apply(_ contributions: [Contribution], policy: ModerationPolicy = ModerationPolicy()) {
        for c in contributions where c.kind.isTemporary && policy.evaluate(c, now: now) == .verified {
            guard let wid = c.wayID else { continue }
            switch c.kind {
            case .closure: closedWays.insert(wid)
            case .longQueue:
                let minutes = Double(c.value.filter(\.isNumber)) ?? 10
                queueDelay[wid] = max(queueDelay[wid] ?? 0, minutes * 60)
            default: break
            }
        }
    }
}
