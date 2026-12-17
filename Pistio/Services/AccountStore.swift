import Foundation
import Observation
import UIKit
import GoogleSignIn
import Shared

/// Sign in with Google, or continue as a local guest. The Google client ids come from build settings
/// (Config/Secrets.xcconfig, not committed) into Info.plist; see docs/google-sign-in.md.
@MainActor
@Observable
final class AccountStore {
    private(set) var account: Account?
    private(set) var error: String?
    private(set) var busy = false
    /// Set once the account was deleted on this launch: the app shows a final screen until relaunch,
    /// because the in-memory stores still hold data that is already gone from disk.
    private(set) var deleted = false
    /// The latest Google ID token, to send to the Pistio backend (which must verify it).
    @ObservationIgnored private(set) var idToken: String?
    /// The friends server, told about sign-out and account deletion.
    @ObservationIgnored var server: PistioServer?

    private static let key = "account"

    init() {
        if let s = UserDefaults.standard.string(forKey: Self.key) {
            account = try? PistioJson.shared.decodeAccount(s: s)
        }
    }

    /// Google client id configured for this build?
    var isConfigured: Bool {
        (Bundle.main.object(forInfoDictionaryKey: "GIDClientID") as? String)?
            .hasSuffix(".apps.googleusercontent.com") == true
    }

    /// Refreshes the Google session at launch (silently; no UI).
    func restore() async {
        guard isConfigured, GIDSignIn.sharedInstance.hasPreviousSignIn() else { return }
        if let user = try? await GIDSignIn.sharedInstance.restorePreviousSignIn() { accept(user) }
    }

    func signIn() async {
        guard isConfigured else {
            error = "Google sign-in isn't configured for this build."; return
        }
        guard let root = UIApplication.shared.connectedScenes
            .compactMap({ ($0 as? UIWindowScene)?.keyWindow?.rootViewController }).first else { return }
        busy = true
        defer { busy = false }
        do {
            let result = try await GIDSignIn.sharedInstance.signIn(withPresenting: root)
            accept(result.user)
        } catch GIDSignInError.canceled {
            // User closed the sheet.
        } catch {
            self.error = "Couldn't sign in with Google. Check your connection and try again."
        }
    }

    func handle(_ url: URL) -> Bool { GIDSignIn.sharedInstance.handle(url) }

    /// Use Pistio without a Google account: a local profile that stays on this device.
    /// Recording, navigation and the logbook work fully; friends see the name "Guest".
    func continueAsGuest() {
        save(Account(id: "guest-\(UUID().uuidString.prefix(8))", email: nil, name: "Guest",
                     pictureUrl: nil, signedInAt: Date().epoch))
    }

    func signOut() {
        if isConfigured { GIDSignIn.sharedInstance.signOut() }
        idToken = nil
        server?.signOut()
        account = nil
        UserDefaults.standard.removeObject(forKey: Self.key)
    }

    /// Revokes Pistio's Google access and forgets the account. AppModel.deleteAccount() wipes the rest.
    func deleteAccount() async {
        // Friends, groups and shared location on the server go first, while there's still a session.
        await server?.deleteAccount()
        if isConfigured { try? await GIDSignIn.sharedInstance.disconnect() }
        signOut()
        deleted = true
    }

    private func accept(_ user: GIDGoogleUser) {
        guard let token = user.idToken?.tokenString,
              let a = PistioCore.shared.account(idToken: token, now: Date().epoch) else {
            error = "Google didn't return an account."; return
        }
        idToken = token
        error = nil
        save(a)
    }

    private func save(_ a: Account) {
        account = a
        UserDefaults.standard.set(PistioJson.shared.encodeAccount(account: a), forKey: Self.key)
    }
}
