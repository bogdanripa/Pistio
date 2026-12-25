import Foundation
import Observation
import UIKit
import GoogleSignIn
import AuthenticationServices
import Shared

/// Sign in with Apple or Google (an account is required: friends and live locations go through the server). The Google client ids come from build settings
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
    /// Waiting for the server to confirm the account's deletion.
    private(set) var deleting = false
    /// Why the last deletion wasn't confirmed (nothing was erased); shown in Settings until dismissed.
    var deletionProblem: AccountDeletion.Outcome?
    /// The latest Google ID token, to send to the Pistio backend (which must verify it).
    @ObservationIgnored private(set) var idToken: String?
    /// The friends server, told about sign-out and account deletion.
    @ObservationIgnored var server: PistioServer?

    /// The account just left this phone, whichever way: what was only its (friends, chats) goes too.
    @ObservationIgnored var onSignedOut: () -> Void = {}
    /// Someone is signing in; called before the app shows them.
    @ObservationIgnored var onSigningIn: (Account) -> Void = { _ in }

    private static let key = "account"

    init() {
        if let s = UserDefaults.standard.string(forKey: Self.key) {
            account = try? PistioJson.shared.decodeAccount(s: s)
        }
        // Guest profiles from earlier builds: sign-in is required now.
        #if DEBUG || PISTIO_REPLAY
        let stale = account?.id.hasPrefix("guest-") == true
        #else
        let stale = account?.id.hasPrefix("guest-") == true || account?.id.hasPrefix("dev-") == true
        #endif
        if stale {
            account = nil
            UserDefaults.standard.removeObject(forKey: Self.key)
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
        do { accept(try await GIDSignIn.sharedInstance.restorePreviousSignIn()) } catch {
            Diag.log("auth", "google_restore_failed", ["why": (error as NSError).domain, "code": (error as NSError).code], level: "warn")
        }
    }

    func signIn() async {
        guard isConfigured else {
            Diag.log("auth", "google_failed", ["why": "not_configured"], level: "error")
            error = texts.googleSignInIsntConfiguredFor; return
        }
        guard let root = UIApplication.shared.connectedScenes
            .compactMap({ ($0 as? UIWindowScene)?.keyWindow?.rootViewController }).first else {
            Diag.log("auth", "google_failed", ["why": "no_window"], level: "error"); return
        }
        busy = true
        defer { busy = false }
        do {
            let result = try await GIDSignIn.sharedInstance.signIn(withPresenting: root)
            if accept(result.user) { Diag.log("auth", "google_ok") }
        } catch GIDSignInError.canceled {
            // User closed the sheet.
            Diag.log("auth", "google_cancelled")
        } catch {
            let e = error as NSError
            Diag.log("auth", "google_failed", ["why": e.domain, "code": e.code], level: "error")
            self.error = texts.couldntSignInWithGoogle
        }
    }

    func handle(_ url: URL) -> Bool { GIDSignIn.sharedInstance.handle(url) }

    /// The Apple identity token (and, on first sign-in only, the name), to trade for a server session.
    @ObservationIgnored private(set) var apple: (identityToken: String, authorizationCode: String?, fullName: String?)?

    var isApple: Bool { account?.id.hasPrefix("apple:") == true }

    func configure(_ request: ASAuthorizationAppleIDRequest) {
        Analytics.tap("sign_in_apple")
        request.requestedScopes = [.fullName, .email]
    }

    /// Result of the Sign in with Apple button.
    func signInWithApple(_ result: Result<ASAuthorization, Error>) {
        switch result {
        case .failure(let e):
            let cancelled = (e as? ASAuthorizationError)?.code == .canceled
            if cancelled { Diag.log("auth", "apple_cancelled") } else {
                Diag.log("auth", "apple_failed", ["why": (e as NSError).domain, "code": (e as NSError).code], level: "error")
                error = texts.couldntSignInWithApple
            }
        case .success(let auth):
            guard let c = auth.credential as? ASAuthorizationAppleIDCredential,
                  let tokenData = c.identityToken, let token = String(data: tokenData, encoding: .utf8) else {
                Diag.log("auth", "apple_failed", ["why": "no_token"], level: "error")
                error = texts.appleDidntReturnAnAccount; return
            }
            // Apple gives the name only the first time; keep the one we had otherwise.
            let given = [c.fullName?.givenName, c.fullName?.familyName].compactMap { $0 }.joined(separator: " ")
            let name = given.isEmpty ? (account?.id == "apple:\(c.user)" ? account?.name : nil) ?? "Skier" : given
            apple = (token, c.authorizationCode.flatMap { String(data: $0, encoding: .utf8) }, given.isEmpty ? nil : given)
            error = nil
            save(Account(id: "apple:\(c.user)", email: c.email ?? account?.email, name: name,
                         pictureUrl: nil, signedInAt: Date().epoch))
            Diag.log("auth", "apple_ok", ["name_given": !given.isEmpty])
        }
    }

    /// Store reviewer sign-in: trades the review account's email and password for a server session, then
    /// signs in like Google does. The password is never stored or logged. Returns an error to show under
    /// the fields, or nil on success.
    func signInReview(email: String, password: String, speech sp: Speech) async -> String? {
        guard let server else { return sp.texts.couldntSignInTryAgain }
        busy = true
        defer { busy = false }
        let mail = email.trimmingCharacters(in: .whitespacesAndNewlines)
        do {
            let user = try await reviewWithRetry(server, email: mail, password: password)
            error = nil
            save(Account(id: user.id, email: mail, name: user.name, pictureUrl: nil, signedInAt: Date().epoch))
            Diag.log("account", "review_signin_ok")
            return nil
        } catch let e as PistioServer.ServerError {
            Diag.log("account", "review_signin_failed", ["status": e.status, "code": e.code], level: "warn")
            switch e.status {
            case 401: return sp.texts.wrongEmailOrPassword
            case 429: return sp.texts.tooManyAttemptsTryAgain
            case 404: return sp.texts.reviewerSignInIsntAvailable
            default: return sp.texts.couldntSignInTryAgain
            }
        } catch {
            Diag.log("account", "review_signin_failed", ["error": "network"], level: "warn")
            return sp.texts.couldntSignInCheckYour
        }
    }

    /// The reviewer sign-in, tried up to three times when the server is restarting or slow to answer (5xx,
    /// timeout, no connection), a few seconds apart with jitter. Wrong credentials, a rate limit or "not
    /// configured" come back at once: trying again wouldn't change them.
    private func reviewWithRetry(_ server: PistioServer, email: String, password: String) async throws -> (id: String, name: String) {
        let backoff = Backoff(baseS: 2, maxS: 8)
        while true {
            do {
                return try await server.signInReview(email: email, password: password)
            } catch {
                let status = PistioServer.status(of: error)
                guard status != 429, Backoff.companion.isTransient(status: Int32(status)), backoff.failures < 2 else { throw error }
                _ = backoff.failed(now: Date().epoch)
                Diag.log("account", "review_signin_retry", ["status": status, "attempt": Int(backoff.failures)])
                try? await Task.sleep(nanoseconds: UInt64(backoff.waitS(now: Date().epoch) * 1_000_000_000))
            }
        }
    }

    #if DEBUG
    /// Simulator tests on the build Mac (`-testAccount <slot> -testKey <key>`): signs in as the test user
    /// `google:pistio-test-<slot>` with a real server session, so sign-out, account deletion and live
    /// location can be tested. The key comes from ~/.pistio on the Mac, never from the repo.
    func signInTest(key: String, slot: String) async {
        guard let server else { return }
        do {
            let user = try await server.signInTest(key: key, slot: slot)
            error = nil
            // Account ids are stored without the "google:" prefix, like a Google sign-in.
            let id = user.id.hasPrefix("google:") ? String(user.id.dropFirst("google:".count)) : user.id
            save(Account(id: id, email: nil, name: user.name, pictureUrl: nil, signedInAt: Date().epoch))
            Diag.log("account", "test_signin_ok")
        } catch {
            Diag.log("account", "test_signin_failed", ["status": PistioServer.status(of: error)], level: "warn")
        }
    }
    #endif

    #if DEBUG || PISTIO_REPLAY
    /// Simulator testing only: a local profile (never in App Store builds).
    func continueAsDeveloper() {
        save(Account(id: "dev-\(UUID().uuidString.prefix(8))", email: nil, name: "Developer", pictureUrl: nil, signedInAt: Date().epoch))
    }
    #endif

    func signOut() {
        Diag.log("account", "signed_out")
        if isConfigured { GIDSignIn.sharedInstance.signOut() }
        idToken = nil
        apple = nil
        let push = UserDefaults.standard.string(forKey: "serverPushToken")
        server?.signOut(pushToken: push)
        // The server forgets this iPhone's notifications too: the next sign-in registers it again.
        for k in ["serverPushToken", "pushTokenSent"] { UserDefaults.standard.removeObject(forKey: k) }
        account = nil
        UserDefaults.standard.removeObject(forKey: Self.key)
        onSignedOut()
    }

    /// Waiting for the server to sign out every phone.
    private(set) var signingOut = false
    /// Why "On all my phones" failed (the HTTP status; everything stayed signed in); shown in Settings until dismissed.
    var signOutProblem: Int?

    /// Every phone of this account. Only once the server confirmed: otherwise a lost phone would still be signed in.
    func signOutEverywhere() async -> Bool {
        guard !signingOut, let server else { return false }
        signingOut = true
        defer { signingOut = false }
        let status = await server.signOutEverywhere()
        Diag.log("account", "sign_out_everywhere", ["status": status], level: status == 200 ? "info" : "warn")
        guard status == 200 else { signOutProblem = status; return false }
        signOut()
        return true
    }

    /// The server ended this phone's session and only signing in again brings it back: the sign-in screen, and why.
    func signInAgain(_ why: PistioServer.SignInNeeded, speech: Speech) {
        signOut()
        error = SignOut.shared.signInAgain(elsewhere: why == .elsewhere, sp: speech)
    }

    /// Friends, groups, shared location and backups on the server go first, while there's still a session.
    /// True once the server confirmed; otherwise nothing changed and [deletionProblem] says why.
    func deleteOnServer(name: String?) async -> Bool {
        guard !deleting, let account, let server else { return false }
        // Local profiles (simulator only) have nothing on the server.
        if account.id.hasPrefix("dev-") { return true }
        deleting = true
        defer { deleting = false }
        deletionProblem = nil
        let result = await server.deleteAccount { await self.renewSession(name: name) }
        if result != .confirmed {
            // Offline fails at once: let the last alert close first, or the new one may not show.
            try? await Task.sleep(for: .milliseconds(600))
            deletionProblem = result
        }
        return result == .confirmed
    }

    /// A new server session without asking the skier anything: Google can, Apple only right after a sign-in.
    private func renewSession(name: String?) async -> Bool {
        guard let server else { return false }
        if isApple {
            guard let apple else { return false }
            return await server.signInApple(identityToken: apple.identityToken, authorizationCode: apple.authorizationCode,
                                            fullName: apple.fullName ?? name)
        }
        // The store reviewer has no Google account behind the session.
        guard account?.id.hasPrefix("review:") == false else { return false }
        await restore()
        guard let idToken else { return false }
        return await server.signIn(idToken: idToken, name: name)
    }

    /// After the server confirmed: revokes Pistio's Google access and forgets the account.
    /// AppModel.deleteAccount() wipes the rest.
    func finishDeletion() async {
        if isConfigured { try? await GIDSignIn.sharedInstance.disconnect() }
        signOut()
        deleted = true
    }

    @discardableResult private func accept(_ user: GIDGoogleUser) -> Bool {
        guard let token = user.idToken?.tokenString,
              let a = PistioCore.shared.account(idToken: token, now: Date().epoch) else {
            Diag.log("auth", "google_failed", ["why": "no_token"], level: "error")
            error = texts.googleDidntReturnAnAccount; return false
        }
        idToken = token
        error = nil
        save(a)
        return true
    }

    private func save(_ a: Account) {
        onSigningIn(a)
        account = a
        UserDefaults.standard.set(PistioJson.shared.encodeAccount(account: a), forKey: Self.key)
    }
}
