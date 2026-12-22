package app.pistio.android.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.i18n.Texts
import java.util.Locale

/** The app's language (Settings, or the phone's), for places without a [Speech] at hand. AppContainer keeps it current. */
object AppLanguage {
    var lang: Lang by mutableStateOf(Lang.fromTag(Locale.getDefault().toLanguageTag()))

    /** Without the skier's own names for lifts; those come with AppContainer.speech(). */
    val speech: Speech get() = Speech.of(lang)
}

/** Every text, in the app's language (`shared/strings/<language>.json`). */
val texts: Texts get() = AppLanguage.lang.texts
