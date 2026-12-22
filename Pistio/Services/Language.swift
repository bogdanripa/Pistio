import Foundation
import Shared

/// The phone's language as Pistio sees it: the best match between the languages the skier prefers (or picked for
/// Pistio in iPhone Settings) and the ones the app declares (`CFBundleLocalizations`). `Locale.current` isn't it:
/// iOS reports it in a language the app declares, so with English alone a Romanian iPhone counted as English.
var phoneLanguageTag: String { Bundle.main.preferredLocalizations.first ?? Locale.current.identifier }

/// Every text, in the app's language (`shared/strings/<language>.json`).
@MainActor var texts: Texts { Lang.companion.fromTag(tag: AppModel.shared.settings.languageTag).texts }

/// "mountain restaurant" → "Mountain restaurant": the first letter only, so names keep their own capitals.
func sentence(_ s: String) -> String { s.prefix(1).uppercased() + s.dropFirst() }
