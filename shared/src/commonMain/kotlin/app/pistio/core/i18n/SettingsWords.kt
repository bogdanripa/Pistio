package app.pistio.core.i18n

/** Settings, once for both apps. */
object SettingsWords {
    fun title(sp: Speech) = sp.t("Settings", "Setări")
    fun done(sp: Speech) = sp.t("Done", "Gata")
    fun cancel(sp: Speech) = sp.t("Cancel", "Anulează")

    fun you(sp: Speech) = sp.t("You", "Tu")
    fun displayName(sp: Speech) = sp.t("Display name", "Numele tău")
    fun ability(sp: Speech) = sp.t("Ability", "Nivel")
    /** [key]: beginner, intermediate or advanced, in any case. */
    fun level(key: String, sp: Speech) = when (key.lowercase()) {
        "beginner" -> sp.t("Beginner", "Începător")
        "advanced" -> sp.t("Advanced", "Avansat")
        else -> sp.t("Intermediate", "Mediu")
    }
    fun addPhoto(sp: Speech) = sp.t("Add a photo", "Adaugă o poză")
    fun changePhoto(sp: Speech) = sp.t("Change photo", "Schimbă poza")
    fun googlePhoto(sp: Speech) = sp.t("Use my Google photo", "Folosește poza de la Google")
    fun photoFailed(sp: Speech) = sp.t("Couldn't upload. Check your connection.", "Nu s-a urcat. Verifică netul.")

    fun slopes(sp: Speech) = sp.t("Slopes on my routes", "Pârtii pe rutele mele")
    fun blue(sp: Speech) = sp.t("Blue slopes", "Pârtii albastre")
    fun red(sp: Speech) = sp.t("Red slopes", "Pârtii roșii")
    fun black(sp: Speech) = sp.t("Black slopes", "Pârtii negre")
    fun slopesHelp(sp: Speech) = sp.t("Avoid: only if there's no other way. Rather not: only when it saves a lot of time.",
        "„Evită”: doar dacă nu există alt drum. „Mai bine nu”: doar când câștigi mult timp.")

    fun pace(sp: Speech) = sp.t("Your pace", "Ritmul tău")
    fun paceEmpty(sp: Speech) = sp.t("Pistio learns how fast you ski each colour, walk, and wait at lifts from the days you record, so times fit you. Record a day to start.",
        "Pistio învață din zilele tale cât de repede schiezi pe fiecare culoare, cât mergi pe jos și cât aștepți la lift, ca timpii să fie ai tăi. Începe cu o zi înregistrată.")
    fun paceHelp(sp: Speech) = sp.t("Learned from your recorded days; recent days count most.", "Învățat din zilele tale; cele recente contează cel mai mult.")
    fun paceReset(sp: Speech) = sp.t("Reset my pace", "Resetează ritmul")

    fun area(sp: Speech) = sp.t("Ski area", "Zona de schi")
    fun here(sp: Speech) = sp.t("Here", "Aici")
    fun notAtArea(sp: Speech) = sp.t("Not at a ski area", "Nu ești într-o zonă de schi")
    fun refreshMap(sp: Speech) = sp.t("Refresh map data", "Actualizează harta")
    fun liftsClose(hour: Int, sp: Speech) = sp.t("Lifts close at $hour:00", "Lifturile se închid la $hour:00")
    fun areaHelp(sp: Speech) = sp.t("Opens by itself where you are; areas you've visited work offline.",
        "Se deschide singură unde ești; zonele în care ai fost merg și offline.")

    fun privacy(sp: Speech) = sp.t("Privacy", "Intimitate")
    fun shareLocation(sp: Speech) = sp.t("Share my live location with friends", "Arată-le prietenilor unde sunt, live")
    fun shareWaits(sp: Speech) = sp.t("Share my lift waits", "Trimite cât aștept la lift")
    fun privacyHelp(sp: Speech) = sp.t("While you ski, friends at the same ski area as you see where you are. Lift waits help everyone avoid the queues and never show your name.",
        "Cât schiezi, prietenii din aceeași zonă văd unde ești. Timpii de la lift îi ajută pe toți să ocolească cozile și nu-ți arată niciodată numele.")

    fun voice(sp: Speech) = sp.t("Voice", "Voce")
    fun guidance(sp: Speech) = sp.t("Spoken guidance", "Indicații vocale")
    /** In both languages: whoever can't read the one on screen must still find it. */
    const val LANGUAGE = "Language · Limba"
    fun phoneDefault(sp: Speech) = sp.t("Phone default", "Ca telefonul")
    fun voiceHelp(sp: Speech) = sp.t("Quiet until a junction or lift is coming up. Try “take me to slope 32”.",
        "Tace până aproape de o intersecție sau de un lift. Zi-i „du-mă la pârtia 32”.")

    fun account(sp: Speech) = sp.t("Account", "Cont")
    fun signedInAs(sp: Speech) = sp.t("Signed in as", "Conectat ca")
    fun signOut(sp: Speech) = sp.t("Sign out", "Ieși din cont")
    fun deleteAccount(sp: Speech) = sp.t("Delete account", "Șterge contul")
    fun deleteHelp(sp: Speech) = sp.t("Deleting erases everything Pistio keeps on this phone.", "Ștergerea elimină tot ce ține Pistio pe telefonul ăsta.")
    fun deleteTitle(sp: Speech) = sp.t("Delete your account?", "Îți ștergi contul?")
    fun delete(sp: Speech) = sp.t("Delete", "Șterge")
    fun deleteText(sp: Speech) = sp.t("This signs you out of Google and erases everything Pistio keeps on this phone: your logbook and ski days, friends, crew, unsent reports and settings. " +
        "It can't be undone. Data you shared with others is handled as described in the privacy policy; email support@pistioapp.com to have it removed.",
        "Te scoate din contul Google și șterge tot ce ține Pistio pe telefonul ăsta: jurnalul și zilele de schi, prietenii, gașca, raportările netrimise și setările. " +
        "Nu se poate anula. Datele pe care le-ai trimis altora sunt tratate după politica de confidențialitate; scrie la support@pistioapp.com ca să le ștergem.")
    fun deletedTitle(sp: Speech) = sp.t("Your account is deleted", "Contul tău e șters")
    fun deletedText(sp: Speech) = sp.t("Pistio signed you out, removed its access to your Google account and erased its data on this phone. Next time you open Pistio it starts fresh. " +
        "To delete anything you shared with friends or the map, email support@pistioapp.com from your Google address.",
        "Pistio te-a scos din cont, a renunțat la accesul la contul tău Google și și-a șters datele de pe telefon. Data viitoare pornește de la zero. " +
        "Ca să ștergem și ce ai trimis prietenilor sau pe hartă, scrie la support@pistioapp.com de pe adresa ta Google.")
    fun emailSupport(sp: Speech) = sp.t("Email support@pistioapp.com", "Scrie la support@pistioapp.com")

    fun about(sp: Speech) = sp.t("About", "Despre")
    fun version(sp: Speech) = sp.t("Version", "Versiune")
    fun privacyPolicy(sp: Speech) = sp.t("Privacy policy", "Politica de confidențialitate")

    // The Founding Skier badge.
    fun badges(sp: Speech) = sp.t("My badges", "Insignele mele")
    fun badgeFree(sp: Speech) = sp.t("Free for life", "Gratuit pe viață")
    fun badgeDays(sp: Speech) = sp.t("Recorded ski days", "Zile de schi înregistrate")
    /** Counts friends who came through my invite and have skied a day, not invites sent. */
    fun badgeFriends(sp: Speech) = sp.t("Invited friends who skied a day", "Prieteni invitați care au schiat o zi")
    fun badgeRule(sp: Speech) = sp.t("A day counts when it's recorded with Pistio (not imported), backed up, and has at least 3 runs and 300 m of descent.",
        "O zi contează dacă e înregistrată cu Pistio (nu importată), salvată online și are cel puțin 3 coborâri și 300 m diferență.")
    fun badgePlaces(n: Int, sp: Speech) = sp.t("$n places left · Free for life", "$n locuri rămase · Gratuit pe viață")
    fun shareBadge(sp: Speech) = sp.t("Share my badge", "Arată-mi insigna")
    fun inviteFriends(sp: Speech) = sp.t("Invite friends", "Invită prieteni")
}
