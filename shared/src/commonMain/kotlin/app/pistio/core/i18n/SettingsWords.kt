package app.pistio.core.i18n

import kotlinx.datetime.LocalDate

/** Settings, once for both apps. */
object SettingsWords {
    fun title(sp: Speech) = sp.texts.settings
    fun done(sp: Speech) = sp.texts.done
    fun cancel(sp: Speech) = sp.texts.cancel

    fun you(sp: Speech) = sp.texts.you
    fun displayName(sp: Speech) = sp.texts.displayName
    fun ability(sp: Speech) = sp.texts.ability
    /** [key]: beginner, intermediate or advanced, in any case. */
    fun level(key: String, sp: Speech) = when (key.lowercase()) {
        "beginner" -> sp.texts.beginner
        "advanced" -> sp.texts.advanced
        else -> sp.texts.intermediate
    }
    fun addPhoto(sp: Speech) = sp.texts.addAPhoto
    fun changePhoto(sp: Speech) = sp.texts.changePhoto
    fun googlePhoto(sp: Speech) = sp.texts.useMyGooglePhoto
    fun photoFailed(sp: Speech) = sp.texts.couldntUploadCheckYourConnection

    fun slopes(sp: Speech) = sp.texts.slopesOnMyRoutes
    fun green(sp: Speech) = sp.texts.greenSlopes
    fun blue(sp: Speech) = sp.texts.blueSlopes
    fun red(sp: Speech) = sp.texts.redSlopes
    fun black(sp: Speech) = sp.texts.blackSlopes
    fun slopesHelp(sp: Speech) = sp.texts.avoidOnlyIfTheresNo

    fun pace(sp: Speech) = sp.texts.yourPace
    fun paceEmpty(sp: Speech) = sp.texts.pistioLearnsHowFastYou
    fun paceHelp(ref: app.pistio.core.routing.PaceReference, sp: Speech) = sp.texts.paceAgainstTheMedian(ref.skiers)
    /** Its own switch, off until turned on: the lift waits switch never covered it. */
    fun paceCount(sp: Speech) = sp.texts.paceCount
    fun paceCountHelp(sp: Speech) = sp.texts.paceCountHelp
    fun paceReset(sp: Speech) = sp.texts.resetMyPace

    fun area(sp: Speech) = sp.texts.skiArea
    fun here(sp: Speech) = sp.texts.here
    fun notAtArea(sp: Speech) = sp.texts.notAtASkiArea
    fun refreshMap(sp: Speech) = sp.texts.refreshMapData
    fun areaHelp(sp: Speech) = sp.texts.opensByItselfWhereYou

    fun privacy(sp: Speech) = sp.texts.privacy
    fun shareLocation(sp: Speech) = sp.texts.shareMyLiveLocationWith
    fun shareWaits(sp: Speech) = sp.texts.shareMyLiftWaits
    fun newSlopes(sp: Speech) = sp.texts.newSlopesSwitch
    fun privacyHelp(sp: Speech) = sp.texts.whileYouSkiFriendsAt

    fun voice(sp: Speech) = sp.texts.voice
    fun guidance(sp: Speech) = sp.texts.spokenGuidance
    /** In English next to the skier's own: whoever can't read the one on screen must still find it. */
    fun language(sp: Speech) = listOf("Language", sp.texts.languageTitle).distinct().joinToString(" · ")
    fun phoneDefault(sp: Speech) = sp.texts.phoneDefault
    fun voiceHelp(sp: Speech) = sp.texts.quietUntilAJunctionOr
    /** The phone's own voices only: Pistio never downloads one. */
    fun betterVoice(sp: Speech) = sp.texts.getABetterVoice
    fun betterVoiceIphone(sp: Speech) = sp.texts.betterVoiceIphone
    fun betterVoiceAndroid(sp: Speech) = sp.texts.betterVoiceAndroid
    fun voiceSettings(sp: Speech) = sp.texts.openVoiceSettings
    fun hearVoice(sp: Speech) = sp.texts.hearTheVoice
    fun ownVoice(sp: Speech) = sp.texts.ownVoice
    /** Its licence asks us to say that a computer makes it. */
    fun ownVoiceAbout(sp: Speech) = sp.texts.ownVoiceAbout
    fun ownVoiceTerms(sp: Speech) = sp.texts.ownVoiceTerms
    const val VOICE_TERMS = "https://pistioapp.com/terms.html#voice"
    /** Real guidance, so it shows how names sound too. */
    fun voiceSample(sp: Speech) = sp.texts.voiceSample

    fun account(sp: Speech) = sp.texts.account
    fun signedInAs(sp: Speech) = sp.texts.signedInAs
    fun signOut(sp: Speech) = sp.texts.signOutTitle
    fun deleteAccount(sp: Speech) = sp.texts.deleteAccount
    fun deleteHelp(sp: Speech) = sp.texts.deletingErasesEverythingPistioKeeps
    fun deleteTitle(sp: Speech) = sp.texts.deleteYourAccount
    fun delete(sp: Speech) = sp.texts.deleteLabel
    fun deleteText(sp: Speech) = sp.texts.thisSignsYouOutOf
    fun deletedTitle(sp: Speech) = sp.texts.yourAccountIsDeleted
    fun deletedText(sp: Speech) = sp.texts.pistioSignedYouOutRemoved
    fun emailSupport(sp: Speech) = sp.texts.emailSupportPistioappCom

    fun about(sp: Speech) = sp.texts.about
    fun version(sp: Speech) = sp.texts.version
    fun privacyPolicy(sp: Speech) = sp.texts.privacyPolicy

    // The Founding Skier badge.
    fun badges(sp: Speech) = sp.texts.myBadges
    fun badgeFree(sp: Speech) = sp.texts.freeForLife
    /** "Free for life · 20 December 2026", from the server's "2026-12-20". */
    fun badgeEarned(on: String, sp: Speech): String {
        val d = runCatching { LocalDate.parse(on) }.getOrNull() ?: return "${badgeFree(sp)} · $on"
        val dot = if (sp.lang == Lang.DE) "." else ""
        return "${badgeFree(sp)} · ${d.dayOfMonth}$dot ${sp.texts.monthNames.split(' ')[d.monthNumber - 1]} ${d.year}"
    }
    fun badgeDays(sp: Speech) = sp.texts.recordedSkiDays
    /** Counts friends who came through my invite and have skied a day, not invites sent. */
    fun badgeFriends(sp: Speech) = sp.texts.invitedFriendsWhoSkiedA
    fun badgeRule(sp: Speech) = sp.texts.aDayCountsWhenIts
    /** What the badge brings, or that they're all taken. Never how many are left. */
    fun badgeOffer(open: Boolean, sp: Speech) = if (open) sp.texts.freeForLife else sp.texts.allFoundingPlacesTaken
    fun shareBadge(sp: Speech) = sp.texts.shareMyBadge
    fun inviteFriends(sp: Speech) = sp.texts.inviteFriends
}
